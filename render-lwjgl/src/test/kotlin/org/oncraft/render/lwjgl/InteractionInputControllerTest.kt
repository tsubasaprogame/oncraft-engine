package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderChoice
import org.oncraft.render.api.RenderCommandKind
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionInputControllerTest {
    private val choices = listOf(
        RenderChoice("disabled-0", "Недоступно", enabled = false),
        RenderChoice("first", "Первый"),
        RenderChoice("disabled-2", "Тоже недоступно", enabled = false),
        RenderChoice("last", "Последний"),
    )

    @Test
    fun `focus moves cyclically and skips disabled choices without renumbering them`() {
        val controller = InteractionInputController { error("No command expected") }
        controller.sync(choices, "node", null, 0f, 0f)

        assertEquals(1, controller.focusedChoiceIndex)
        controller.moveFocus(1, choices)
        assertEquals(3, controller.focusedChoiceIndex)
        controller.moveFocus(1, choices)
        assertEquals(1, controller.focusedChoiceIndex)
        controller.moveFocus(-1, choices)
        assertEquals(3, controller.focusedChoiceIndex)
        assertNull(controller.activateNumber(choices, 3, sessionId = "session"))
    }

    @Test
    fun `Enter click and number repeat emit nothing until their command is acknowledged`() {
        var nextId = 0
        val controller = InteractionInputController { "cmd-${++nextId}" }
        controller.sync(choices, "node", null, 0f, 0f)

        val first = controller.activateFocused(choices, sessionId = "session")

        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, first?.kind)
        assertEquals("cmd-1", first?.commandId)
        assertEquals("session", first?.sessionId)
        assertEquals("first", first?.choiceId)
        assertNull(controller.activateFocused(choices, sessionId = "session"))
        assertNull(controller.clickChoice(choices, 3, sessionId = "session"))
        assertNull(controller.activateNumber(choices, 2, sessionId = "session"))
        assertEquals(1, nextId)

        controller.acknowledge(CommandAck(commandId = "other", accepted = true))
        assertNull(controller.activateFocused(choices, sessionId = "session"))
        controller.acknowledge(CommandAck(commandId = "cmd-1", accepted = false, code = "REJECTED"))

        val retry = controller.clickChoice(choices, 3, sessionId = "session")
        assertEquals("cmd-2", retry?.commandId)
        assertEquals("last", retry?.choiceId)
        assertEquals(RenderCommandKind.CHOOSE_DIALOGUE, retry?.kind)
    }

    @Test
    fun `mouse click uses original list indexes and disabled choices emit nothing`() {
        var nextId = 0
        val controller = InteractionInputController { "click-${++nextId}" }
        controller.sync(choices, "node", null, 0f, 0f)

        assertNull(controller.clickChoice(choices, 0, sessionId = "session"))
        val command = controller.clickChoice(choices, 3, sessionId = "session")

        assertEquals("last", command?.choiceId)
        assertEquals("click-1", command?.commandId)
        assertEquals(1, nextId)
    }

    @Test
    fun `activity choice command carries target and choice identifiers`() {
        val controller = InteractionInputController { "activity-command" }
        controller.sync(choices, "activity", "step", 0f, 0f)

        val command = controller.activateFocused(choices, targetId = "delivery")

        assertEquals(RenderCommandKind.CHOOSE_ACTIVITY, command?.kind)
        assertEquals("delivery", command?.targetId)
        assertEquals("first", command?.choiceId)
    }

    @Test
    fun `Home End paging resize and node or step changes control scroll deterministically`() {
        val controller = InteractionInputController { error("No command expected") }
        controller.sync(choices, "node", "step", 500f, 300f)

        controller.endBody(500f)
        controller.endChoices(300f)
        assertEquals(500f, controller.bodyScroll)
        assertEquals(300f, controller.choicesScroll)
        controller.homeBody()
        controller.homeChoices()
        assertEquals(0f, controller.bodyScroll)
        assertEquals(0f, controller.choicesScroll)

        controller.pageBody(1, 100f, 500f)
        controller.scrollChoices(40f, 300f)
        assertEquals(100f, controller.bodyScroll)
        assertEquals(40f, controller.choicesScroll)
        controller.sync(choices, "node", "step", 50f, 20f)
        assertEquals(50f, controller.bodyScroll)
        assertEquals(20f, controller.choicesScroll)

        controller.sync(choices, "next-node", "step", 500f, 300f)
        assertEquals(0f, controller.bodyScroll)
        assertEquals(0f, controller.choicesScroll)
        controller.endBody(500f)
        controller.endChoices(300f)
        controller.sync(choices, "next-node", "next-step", 500f, 300f)
        assertEquals(0f, controller.bodyScroll)
        assertEquals(0f, controller.choicesScroll)
    }

    @Test
    fun `wheel over active body or choices is consumed and never changes the other scroll`() {
        val controller = InteractionInputController { error("No command expected") }
        val layout = InteractionLayout.measure(1280, 720, 1000f, 12)
        controller.sync(choices, "node", null, layout.maxBodyScroll, layout.maxChoicesScroll)

        assertTrue(controller.scrollAt(
            layout,
            layout.body.centerX / 2f,
            layout.body.centerY / 2f,
            60f,
            1280,
            720,
            2560,
            1440,
        ))
        assertEquals(60f, controller.bodyScroll)
        assertEquals(0f, controller.choicesScroll)
        assertTrue(controller.scrollAt(
            layout,
            layout.choicesViewport.centerX / 2f,
            layout.choicesViewport.centerY / 2f,
            30f,
            1280,
            720,
            2560,
            1440,
        ))
        assertEquals(60f, controller.bodyScroll)
        assertEquals(30f, controller.choicesScroll)
    }
}
