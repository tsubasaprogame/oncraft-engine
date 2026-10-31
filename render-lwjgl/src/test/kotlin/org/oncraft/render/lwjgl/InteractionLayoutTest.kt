package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InteractionLayoutTest {
    @Test
    fun `wide layout keeps a seventy thirty body and summary split`() {
        val layout = InteractionLayout.measure(1280, 720, bodyContentHeight = 500f, choiceCount = 3)
        val large = InteractionLayout.measure(1920, 1080, bodyContentHeight = 500f, choiceCount = 3)

        assertTrue(layout.body.width > layout.summary.width * 2f)
        assertTrue(layout.summary.width > 0f)
        assertTrue(layout.choicesViewport.height <= 720f * 0.35f)
        assertEquals(44f, layout.choiceRects.first().height)
        assertTrue(large.body.width > layout.body.width)
    }

    @Test
    fun `narrow layout collapses summary and gives its width to body`() {
        val medium = InteractionLayout.measure(900, 720, bodyContentHeight = 500f, choiceCount = 1)
        val narrow = InteractionLayout.measure(600, 720, bodyContentHeight = 500f, choiceCount = 1)

        assertTrue(medium.summary.width > 0f)
        assertEquals(UiRect.Empty, narrow.summary)
        assertTrue(narrow.body.width > medium.body.width - 300f)
        assertTrue(narrow.body.width > narrow.summary.width)
    }

    @Test
    fun `scroll bounds follow content and resize clamps existing offsets`() {
        val initial = InteractionLayout.measure(
            1280, 720, bodyContentHeight = 1200f, choiceCount = 20,
            bodyScroll = 900f, choicesScroll = 900f,
        )
        val resizedBody = InteractionLayout.measure(
            1280, 720, bodyContentHeight = initial.body.height + 20f, choiceCount = 20,
            bodyScroll = initial.bodyScroll, choicesScroll = initial.choicesScroll,
        )
        val resizedChoices = InteractionLayout.measure(
            1280, 720, bodyContentHeight = 0f, choiceCount = 1,
            bodyScroll = 0f, choicesScroll = initial.choicesScroll,
        )

        assertEquals(initial.maxBodyScroll, initial.bodyScroll)
        assertEquals(initial.maxChoicesScroll, initial.choicesScroll)
        assertEquals(20f, resizedBody.maxBodyScroll)
        assertEquals(20f, resizedBody.bodyScroll)
        assertEquals(0f, resizedChoices.choicesScroll)
    }

    @Test
    fun `choice hit test uses the drawn scrolled rect and independent HiDPI scales`() {
        val layout = InteractionLayout.measure(
            1280, 720, bodyContentHeight = 500f, choiceCount = 12, choicesScroll = 100f,
        )
        val drawn = layout.choiceRects[3]
        val cursorX = drawn.x + drawn.width / 2f
        val cursorY = drawn.y + drawn.height / 2f

        assertEquals(3, layout.choiceAt(cursorX, cursorY, 1280, 720, 1280, 720))
        assertEquals(3, layout.choiceAt(cursorX, cursorY, 1280, 720, 2560, 1080))
        assertNull(layout.choiceAt(2f, 2f, 1280, 720, 2560, 1080))
    }

    @Test
    fun `choice geometry outside its clipped viewport cannot be activated`() {
        val layout = InteractionLayout.measure(
            1280, 720, bodyContentHeight = 500f, choiceCount = 12, choicesScroll = 100f,
        )
        val clipped = layout.choiceRects.last()

        assertTrue(clipped.y >= layout.choicesViewport.bottom)
        assertNull(layout.choiceAt(
            clipped.x + 4f, clipped.y + 4f, 1280, 720, 1280, 720,
        ))
    }
}
