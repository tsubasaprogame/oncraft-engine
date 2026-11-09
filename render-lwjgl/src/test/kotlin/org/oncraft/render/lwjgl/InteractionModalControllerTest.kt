package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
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
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionModalControllerTest {
    @Test
    fun `modal behavior and view model live outside OpenGL source`() {
        val root = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
            .firstOrNull { it.resolve("render-lwjgl/build.gradle.kts").isRegularFile() }
            ?: error("Unable to locate project root")
        val sourceDir = root.resolve("render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl")
        val glSource = sourceDir.resolve("InteractionGlOverlay.kt").readText()

        assertFalse("class InteractionModalController" in glSource)
        assertFalse("data class InteractionGlModel" in glSource)
        assertTrue(sourceDir.resolve("InteractionModalController.kt").isRegularFile())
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

    private companion object {
        const val WIDTH = 1280
        const val HEIGHT = 720
    }
}
