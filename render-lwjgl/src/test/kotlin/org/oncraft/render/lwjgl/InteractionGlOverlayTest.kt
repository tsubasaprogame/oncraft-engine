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

    @Test
    fun `choice then Escape shares one in flight gate until matching ACK`() {
        var nextId = 0
        val controller = InteractionModalController({ "command-${++nextId}" }, UiTheme.DARK)
        val current = snapshot(dialogue = dialogue())
        controller.update(current)

        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()?.kind)
        assertEquals(emptyList(), controller.onKey(current, GLFW_KEY_ESCAPE))
        controller.acknowledge(CommandAck(commandId = "other", accepted = true))
        assertEquals(emptyList(), controller.onKey(current, GLFW_KEY_ESCAPE))

        controller.acknowledge(CommandAck(commandId = "command-1", accepted = true))

        val close = controller.onKey(current, GLFW_KEY_ESCAPE)?.single()
        assertEquals("command-2", close?.commandId)
        assertEquals(RenderCommandKind.CLOSE_DIALOGUE, close?.kind)
    }

    @Test
    fun `Escape then choice shares one in flight gate until matching ACK`() {
        var nextId = 0
        val controller = InteractionModalController({ "command-${++nextId}" }, UiTheme.DARK)
        val current = snapshot(dialogue = dialogue())
        controller.update(current)

        assertEquals(RenderCommandKind.CLOSE_DIALOGUE, controller.onKey(current, GLFW_KEY_ESCAPE)?.single()?.kind)
        assertEquals(emptyList(), controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER))
        controller.acknowledge(CommandAck(commandId = "other", accepted = true))
        assertEquals(emptyList(), controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER))

        controller.acknowledge(CommandAck(commandId = "command-1", accepted = false))

        val choice = controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()
        assertEquals("command-2", choice?.commandId)
        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, choice?.kind)
    }

    @Test
    fun `scale two keeps forty four logical choice pixels and eighty eight physical pixels`() {
        var framebufferWidth = 0
        var framebufferHeight = 0
        withGlOverlay(
            WIDTH * 2,
            HEIGHT * 2,
            { width, height ->
                framebufferWidth = width
                framebufferHeight = height
            },
        ) { overlay ->
            val layout = overlay.draw(
                model().copy(focusedChoiceIndex = -1),
                UiPalette.DARK,
                framebufferWidth,
                framebufferHeight,
                framebufferWidth / 2,
                framebufferHeight / 2,
            )
            val choice = layout.choiceRects.first()
            val physicalX = (choice.centerX * 2f).toInt()
            val physicalY = (choice.y * 2f).toInt()

            assertEquals(44f, choice.height)
            assertColor(
                UiPalette.DARK.choice,
                readPixel(physicalX, physicalY + 84, framebufferWidth, framebufferHeight),
            )
            assertColor(
                UiPalette.DARK.panel,
                readPixel(physicalX, physicalY + 90, framebufferWidth, framebufferHeight),
            )
        }
    }

    @Test
    fun `scale two doubles visible Cyrillic glyph dimensions`() {
        val single = cyrillicPixelBounds(1)
        val double = cyrillicPixelBounds(2)

        assertTrue(single.width > 0 && single.height > 0)
        assertTrue(
            double.width in single.width * 2 - 2..single.width * 2 + 2,
            "Unexpected glyph widths: single=$single, double=$double",
        )
        assertTrue(
            double.height in single.height * 2 - 2..single.height * 2 + 2,
            "Unexpected glyph heights: single=$single, double=$double",
        )
    }

    @Test
    fun `constructor failure releases every resource created before each failure stage`() {
        FailureStage.entries.forEach { stage ->
            val backend = TrackingBackend(stage)
            withFailedConstruction(backend) {
                assertEquals(if (stage == FailureStage.SHADER) 1 else 2, backend.programs.size)
                backend.programs.forEach { assertFalse(glIsProgram(it)) }
                backend.vertexArrays.forEach { assertFalse(glIsVertexArray(it)) }
                backend.buffers.forEach { assertFalse(glIsBuffer(it)) }
                backend.textures.forEach { assertFalse(glIsTexture(it)) }
                backend.fonts.forEach { font -> assertThrows<IllegalStateException> { font.glyph('А'.code) } }
                assertEquals(backend.nativeBuffers.toSet(), backend.freedNativeBuffers.toSet())
                if (stage != FailureStage.SHADER) {
                    assertEquals(2, backend.vertexArrays.size)
                    assertEquals(2, backend.buffers.size)
                    assertEquals(1, backend.textures.size)
                }
                if (stage == FailureStage.ALLOCATION) assertEquals(1, backend.nativeBuffers.size)
                assertEquals(GL_NO_ERROR, glGetError())
            }
        }
    }

    @Test
    fun `modal keyboard paging focus and numeric activation preserve real choices`() {
        var nextId = 0
        val controller = InteractionModalController({ "keyboard-${++nextId}" }, UiTheme.DARK)
        val current = snapshot(
            dialogue = dialogue().copy(
                choices = listOf(
                    RenderChoice("first", "Первый"),
                    RenderChoice("disabled", "Недоступно", enabled = false),
                    RenderChoice("third", "Третий"),
                ),
            ),
        )
        controller.update(current)
        val layout = InteractionLayout.measure(WIDTH, HEIGHT, 2_000f, 3)
        controller.updateLayout(layout)

        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_END)
        assertEquals(layout.maxBodyScroll, controller.update(current)?.bodyScroll)
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_HOME)
        assertEquals(0f, controller.update(current)?.bodyScroll)
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_DOWN)
        assertEquals(layout.body.height, controller.update(current)?.bodyScroll)
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_PAGE_UP)
        assertEquals(0f, controller.update(current)?.bodyScroll)

        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN)
        assertEquals(2, controller.update(current)?.focusedChoiceIndex)
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_UP)
        assertEquals(0, controller.update(current)?.focusedChoiceIndex)
        assertEquals(emptyList(), controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_2))

        val third = controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_3)?.single()
        assertEquals("third", third?.choiceId)
        assertEquals("keyboard-1", third?.commandId)
        controller.onKey(current, GLFW_KEY_F2)
        assertEquals(UiPalette.LIGHT, controller.palette)
        controller.onKey(current, GLFW_KEY_F2)
        assertEquals(UiPalette.DARK, controller.palette)
    }

    @Test
    fun `activity selection exposes other cards rewards and turn in action`() {
        var nextId = 0
        val controller = InteractionModalController({ "activity-${++nextId}" }, UiTheme.DARK)
        val first = activity()
        val second = activity().copy(
            activityId = "report",
            title = "Отчёт",
            body = "Вернуться к заказчику",
            objective = null,
            status = RenderActivityStatus.READY_TO_TURN_IN,
            readyToTurnIn = true,
            canAccept = false,
            canTurnIn = true,
            currentStepId = "return",
            progress = 1,
            reward = RenderReward(
                items = listOf(org.oncraft.render.api.RenderItemReward("data", 2)),
                reputation = mapOf("patrol" to 3),
                unlocks = listOf("dock"),
            ),
        )
        val current = snapshot(activity = first).copy(
            interaction = RenderInteraction(credits = 250, activities = listOf(first, second)),
        )
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT)
        controller.onKey(current, GLFW_KEY_TAB)
        assertEquals("Доставка", controller.update(current)?.subtitle)

        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT)
        val selected = controller.update(current)

        assertEquals("Отчёт", selected?.subtitle)
        assertTrue(selected?.body.orEmpty().contains("Доставка"))
        assertFalse(selected?.summaryLines.orEmpty().any { it.startsWith("Цель:") })
        assertTrue(selected?.summaryLines.orEmpty().any { "data ×2" in it })
        assertTrue(selected?.summaryLines.orEmpty().any { "patrol" in it })
        assertTrue(selected?.summaryLines.orEmpty().any { "dock" in it })
        val turnIn = controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()
        assertEquals(RenderCommandKind.TURN_IN_ACTIVITY, turnIn?.kind)
        assertEquals("report", turnIn?.targetId)

        controller.acknowledge(CommandAck(commandId = "activity-1", accepted = true))
        controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT)
        assertEquals("Доставка", controller.update(current)?.subtitle)
    }

    @Test
    fun `mouse next activity region selects second card before its gated action`() {
        var nextId = 0
        val controller = InteractionModalController({ "mouse-activity-${++nextId}" }, UiTheme.DARK)
        val first = activity()
        val second = activity().copy(activityId = "report", title = "Отчёт")
        val current = snapshot(activity = first).copy(
            interaction = RenderInteraction(credits = 250, activities = listOf(first, second)),
        )
        controller.onKey(current, GLFW_KEY_TAB)
        val presented = controller.update(current)!!
        val layout = InteractionLayout.measure(
            WIDTH,
            HEIGHT,
            500f,
            presented.choices.size,
            activityNavigation = true,
        )
        controller.updateLayout(layout)

        val navigationClick = controller.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            layout.nextActivityRect.centerX,
            layout.nextActivityRect.centerY,
            WIDTH,
            HEIGHT,
            WIDTH * 2,
            HEIGHT * 2,
        )

        assertEquals(emptyList(), navigationClick)
        assertEquals("Отчёт", controller.update(current)?.subtitle)
        val accept = controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()
        assertEquals(RenderCommandKind.ACCEPT_ACTIVITY, accept?.kind)
        assertEquals("report", accept?.targetId)
        assertEquals("mouse-activity-1", accept?.commandId)
        assertEquals(emptyList(), controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER))
        controller.acknowledge(CommandAck(commandId = "mouse-activity-1", accepted = true))
        assertEquals("mouse-activity-2", controller.onKey(current, org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER)?.single()?.commandId)
    }

    @Test
    fun `mouse and scroll are consumed only by an active laid out modal`() {
        val controller = InteractionModalController({ "unused" }, UiTheme.DARK)
        val current = snapshot(dialogue = dialogue())

        assertFalse(controller.scroll(0f, 0f, 10f, WIDTH, HEIGHT, WIDTH, HEIGHT))
        assertNull(controller.mouseButton(GLFW_MOUSE_BUTTON_LEFT, GLFW_PRESS, 0f, 0f, WIDTH, HEIGHT, WIDTH, HEIGHT))
        controller.update(current)
        assertFalse(controller.scroll(0f, 0f, 10f, WIDTH, HEIGHT, WIDTH, HEIGHT))
        assertEquals(emptyList(), controller.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            0f,
            0f,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        ))

        controller.updateLayout(InteractionLayout.measure(WIDTH, HEIGHT, 1_000f, 1))
        assertEquals(emptyList(), controller.mouseButton(
            org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT,
            GLFW_PRESS,
            0f,
            0f,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        ))
        assertEquals(emptyList(), controller.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            org.lwjgl.glfw.GLFW.GLFW_RELEASE,
            0f,
            0f,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        ))
        assertEquals(emptyList(), controller.mouseButton(
            GLFW_MOUSE_BUTTON_LEFT,
            GLFW_PRESS,
            0f,
            0f,
            WIDTH,
            HEIGHT,
            WIDTH,
            HEIGHT,
        ))
        assertTrue(controller.isActive)
        assertNull(controller.update(current.copy(interaction = null)))
        assertFalse(controller.isActive)
    }

    @Test
    fun `Tab returns to terminal dialogue and projects facility and ready status`() {
        val controller = InteractionModalController({ "projection" }, UiTheme.DARK)
        val ready = activity().copy(
            status = RenderActivityStatus.READY_TO_TURN_IN,
            readyToTurnIn = true,
            canAccept = false,
        )
        val current = snapshot(dialogue = dialogue().copy(terminal = true), activity = ready).copy(
            location = RenderLocation(
                kind = RenderLocationKind.FACILITY,
                facilityId = "facility",
                facilities = listOf(org.oncraft.render.api.RenderFacility("facility", "Порт", "DOCK")),
            ),
        )
        controller.onKey(current, GLFW_KEY_TAB)
        assertEquals("Задания", controller.update(current)?.title)

        controller.onKey(current, GLFW_KEY_TAB)
        val projected = controller.update(current)

        assertEquals("Завершено", projected?.status)
        assertTrue(projected?.summaryLines.orEmpty().contains("Порт"))
        assertTrue(projected?.summaryLines.orEmpty().any { "Готово к сдаче" in it })
        assertEquals(emptyList(), controller.onKey(current, GLFW_KEY_J))
        assertNull(controller.onKey(snapshot(), GLFW_KEY_ESCAPE))
        assertEquals(emptyList(), controller.onKey(snapshot(), GLFW_KEY_TAB))
        assertNull(controller.update(snapshot()))
    }

    private enum class FailureStage { SHADER, FONT, ALLOCATION }

    private class TrackingBackend(private val failure: FailureStage) : InteractionGlResourceBackend {
        private val delegate = DefaultInteractionGlResourceBackend
        val programs = mutableListOf<Int>()
        val vertexArrays = mutableListOf<Int>()
        val buffers = mutableListOf<Int>()
        val textures = mutableListOf<Int>()
        val fonts = mutableListOf<StbFontAtlas>()
        val nativeBuffers = mutableListOf<FloatBuffer>()
        val freedNativeBuffers = mutableListOf<FloatBuffer>()

        override fun createProgram(vertexPath: String, fragmentPath: String): Int {
            if (failure == FailureStage.SHADER && programs.size == 1) error("Injected shader failure")
            return delegate.createProgram(vertexPath, fragmentPath).also(programs::add)
        }

        override fun genVertexArray(): Int = delegate.genVertexArray().also(vertexArrays::add)
        override fun genBuffer(): Int = delegate.genBuffer().also(buffers::add)
        override fun genTexture(): Int = delegate.genTexture().also(textures::add)

        override fun loadFont(): StbFontAtlas {
            if (failure == FailureStage.FONT) error("Injected font failure")
            return delegate.loadFont().also(fonts::add)
        }

        override fun allocateFloat(capacity: Int): FloatBuffer {
            if (failure == FailureStage.ALLOCATION && nativeBuffers.size == 1) error("Injected allocation failure")
            return delegate.allocateFloat(capacity).also(nativeBuffers::add)
        }

        override fun deleteProgram(program: Int) = delegate.deleteProgram(program)
        override fun deleteVertexArray(vao: Int) = delegate.deleteVertexArray(vao)
        override fun deleteBuffer(buffer: Int) = delegate.deleteBuffer(buffer)
        override fun deleteTexture(texture: Int) = delegate.deleteTexture(texture)

        override fun freeFloat(buffer: FloatBuffer) {
            freedNativeBuffers += buffer
            delegate.freeFloat(buffer)
        }
    }

    private fun withFailedConstruction(backend: TrackingBackend, assertions: () -> Unit) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(WIDTH, HEIGHT, "interaction-construction-failure-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            assertThrows<IllegalStateException> { InteractionGlOverlay(backend) }
            assertions()
        } finally {
            glfwDestroyWindow(window)
            glfwTerminate()
        }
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

    private fun withGlOverlay(
        framebufferWidth: Int = WIDTH,
        framebufferHeight: Int = HEIGHT,
        onFramebufferSize: (Int, Int) -> Unit = { _, _ -> },
        block: (InteractionGlOverlay) -> Unit,
    ) {
        assumeTrue(glfwInit())
        glfwDefaultWindowHints()
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE)
        glfwWindowHint(org.lwjgl.glfw.GLFW.GLFW_DECORATED, GLFW_FALSE)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3)
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE)
        val window = glfwCreateWindow(framebufferWidth, framebufferHeight, "interaction-overlay-test", 0L, 0L)
        if (window == 0L) glfwTerminate()
        assumeTrue(window != 0L)
        try {
            glfwMakeContextCurrent(window)
            GL.createCapabilities()
            val actualWidth = MemoryUtil.memAllocInt(1)
            val actualHeight = MemoryUtil.memAllocInt(1)
            try {
                org.lwjgl.glfw.GLFW.glfwGetFramebufferSize(window, actualWidth, actualHeight)
                val width = actualWidth.get(0)
                val height = actualHeight.get(0)
                assertEquals(framebufferWidth to framebufferHeight, width to height)
                glViewport(0, 0, width, height)
                onFramebufferSize(width, height)
            } finally {
                MemoryUtil.memFree(actualWidth)
                MemoryUtil.memFree(actualHeight)
            }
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
            val bottomUp = ByteArray(width * height * 4).also { pixels.get(it) }
            ByteArray(bottomUp.size).also { topDown ->
                val stride = width * 4
                for (y in 0 until height) {
                    System.arraycopy(bottomUp, (height - y - 1) * stride, topDown, y * stride, stride)
                }
            }
        } finally {
            MemoryUtil.memFree(pixels)
        }
    }

    private data class PixelBounds(val width: Int, val height: Int)

    private fun cyrillicPixelBounds(scale: Int): PixelBounds {
        var result = PixelBounds(0, 0)
        var framebufferWidth = 0
        var framebufferHeight = 0
        withGlOverlay(
            WIDTH * scale,
            HEIGHT * scale,
            { width, height ->
                framebufferWidth = width
                framebufferHeight = height
            },
        ) { overlay ->
            val blank = model(body = "А", choices = emptyList()).copy(
                title = "",
                subtitle = "",
                status = "",
                summaryTitle = "",
                summaryLines = emptyList(),
            )
            val layout = overlay.draw(
                blank,
                UiPalette.DARK,
                framebufferWidth,
                framebufferHeight,
                framebufferWidth / scale,
                framebufferHeight / scale,
            )
            val pixels = readPixels(framebufferWidth, framebufferHeight)
            val left = ((layout.body.x + 4f) * scale).toInt()
            val right = ((layout.body.x + 180f) * scale).toInt().coerceAtMost(framebufferWidth - 1)
            val top = ((layout.body.y + 4f) * scale).toInt()
            val bottom = ((layout.body.y + 190f) * scale).toInt()
                .coerceAtMost(((layout.body.bottom - 4f) * scale).toInt())
                .coerceAtMost(framebufferHeight - 1)
            var minX = framebufferWidth
            var minY = framebufferHeight
            var maxX = -1
            var maxY = -1
            for (y in top..bottom) {
                for (x in left..right) {
                    if (pixelChannels(pixels, framebufferWidth, x, y) == colorChannels(UiPalette.DARK.panelRaised)) {
                        continue
                    }
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                }
            }
            if (maxX >= 0) result = PixelBounds(maxX - minX + 1, maxY - minY + 1)
        }
        return result
    }

    private fun readPixel(x: Int, topLeftY: Int, framebufferWidth: Int, framebufferHeight: Int): List<Int> {
        val pixel = MemoryUtil.memAlloc(4)
        return try {
            glReadPixels(x, framebufferHeight - topLeftY - 1, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel)
            (0 until 3).map { pixel.get(it).toInt() and 0xFF }
        } finally {
            MemoryUtil.memFree(pixel)
        }
    }

    private fun pixelChannels(pixels: ByteArray, width: Int, x: Int, topLeftY: Int): List<Int> {
        val offset = (topLeftY * width + x) * 4
        return (0 until 3).map { pixels[offset + it].toInt() and 0xFF }
    }

    private fun colorChannels(color: UiColor): List<Int> = listOf(
        ((color.argb ushr 16) and 0xFF).toInt(),
        ((color.argb ushr 8) and 0xFF).toInt(),
        (color.argb and 0xFF).toInt(),
    )

    private fun assertColor(expected: UiColor, actual: List<Int>) {
        assertEquals(colorChannels(expected), actual)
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
