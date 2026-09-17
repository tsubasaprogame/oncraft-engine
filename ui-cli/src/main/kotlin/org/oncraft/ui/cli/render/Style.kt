package org.oncraft.ui.cli.render

enum class Style {
    NORMAL,
    HEADER,
    SUBHEADER,
    CURRENT,
    VISITED,
    UNVISITED,
    ROUTE,
    PLANET,
    FACILITY,
    PARAM,
    WARNING,
    ERROR,
    SUCCESS
}

data class StyledText(val text: String, val style: Style = Style.NORMAL) {
    companion object {
        fun of(text: String, style: Style) = StyledText(text, style)
        fun normal(text: String) = StyledText(text, Style.NORMAL)
        fun header(text: String) = StyledText(text, Style.HEADER)
        fun subheader(text: String) = StyledText(text, Style.SUBHEADER)
        fun error(text: String) = StyledText(text, Style.ERROR)
        fun success(text: String) = StyledText(text, Style.SUCCESS)
        fun warning(text: String) = StyledText(text, Style.WARNING)
    }
}

typealias StyledLines = List<StyledText>
