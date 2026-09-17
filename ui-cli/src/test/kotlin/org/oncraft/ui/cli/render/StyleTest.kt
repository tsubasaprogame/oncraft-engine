package org.oncraft.ui.cli.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StyleTest {

    @Test
    fun `StyledText default style is NORMAL`() {
        val st = StyledText("hello")
        assertEquals(Style.NORMAL, st.style)
    }

    @Test
    fun `StyledText factory creates correct styles`() {
        assertEquals(Style.HEADER, StyledText.header("x").style)
        assertEquals(Style.ERROR, StyledText.error("x").style)
        assertEquals(Style.SUCCESS, StyledText.success("x").style)
        assertEquals(Style.WARNING, StyledText.warning("x").style)
    }

    @Test
    fun `AnsiRenderer wraps text with ANSI codes`() {
        val rendered = AnsiRenderer.render(StyledText.header("Title"))
        assertTrue(rendered.startsWith("\u001B["))
        assertTrue(rendered.endsWith("\u001B[0m"))
        assertTrue(rendered.contains("Title"))
    }

    @Test
    fun `AnsiRenderer renders list with newlines`() {
        val lines = listOf(
            StyledText.header("A"),
            StyledText.normal("B")
        )
        val rendered = AnsiRenderer.render(lines)
        assertTrue(rendered.contains("\n"))
        assertTrue(rendered.contains("A"))
        assertTrue(rendered.contains("B"))
    }

    @Test
    fun `AnsiRenderer NORMAL resets style`() {
        val rendered = AnsiRenderer.render(StyledText.normal("plain"))
        assertEquals("\u001B[0mplain\u001B[0m", rendered)
    }
}
