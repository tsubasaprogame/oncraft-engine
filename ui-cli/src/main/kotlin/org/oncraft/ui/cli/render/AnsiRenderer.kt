package org.oncraft.ui.cli.render

object AnsiRenderer {
    private const val RESET = "\u001B[0m"

    fun render(styled: StyledText): String =
        ansiCode(styled.style) + styled.text + RESET

    fun render(lines: StyledLines): String =
        lines.joinToString("\n") { render(it) }

    private fun ansiCode(style: Style): String = when (style) {
        Style.NORMAL    -> "\u001B[0m"
        Style.HEADER    -> "\u001B[1;36m"
        Style.SUBHEADER -> "\u001B[36m"
        Style.CURRENT   -> "\u001B[1;32m"
        Style.VISITED   -> "\u001B[90m"
        Style.UNVISITED -> "\u001B[33m"
        Style.ROUTE     -> "\u001B[35m"
        Style.PLANET    -> "\u001B[36m"
        Style.FACILITY  -> "\u001B[1;35m"
        Style.PARAM     -> "\u001B[37m"
        Style.WARNING   -> "\u001B[1;33m"
        Style.ERROR     -> "\u001B[1;31m"
        Style.SUCCESS   -> "\u001B[1;32m"
    }
}
