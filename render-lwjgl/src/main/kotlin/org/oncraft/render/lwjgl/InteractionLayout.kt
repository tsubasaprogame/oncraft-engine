package org.oncraft.render.lwjgl

import kotlin.math.max
import kotlin.math.min

data class UiRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right: Float
        get() = x + width
    val bottom: Float
        get() = y + height
    val centerX: Float
        get() = x + width / 2f
    val centerY: Float
        get() = y + height / 2f

    fun contains(x: Float, y: Float): Boolean = x >= this.x && y >= this.y && x < right && y < bottom

    companion object {
        val Empty = UiRect(0f, 0f, 0f, 0f)
    }
}

data class InteractionLayout(
    val body: UiRect,
    val summary: UiRect,
    val choicesViewport: UiRect,
    val choiceRects: List<UiRect>,
    val bodyScroll: Float,
    val choicesScroll: Float,
    val maxBodyScroll: Float,
    val maxChoicesScroll: Float,
    val previousActivityRect: UiRect = UiRect.Empty,
    val nextActivityRect: UiRect = UiRect.Empty,
) {
    fun choiceAt(
        cursorWindowX: Float,
        cursorWindowY: Float,
        windowWidth: Int,
        windowHeight: Int,
        framebufferWidth: Int,
        framebufferHeight: Int,
    ): Int? {
        if (windowWidth <= 0 || windowHeight <= 0 || framebufferWidth <= 0 || framebufferHeight <= 0) return null
        if (!choicesViewport.contains(cursorWindowX, cursorWindowY)) return null
        return choiceRects.indexOfFirst { it.contains(cursorWindowX, cursorWindowY) }.takeIf { it >= 0 }
    }

    companion object {
        private const val PADDING = 24f
        private const val GAP = 16f
        private const val HEADER = 48f
        private const val CHOICE_HEIGHT = 44f
        private const val CHOICE_GAP = 8f
        private const val SUMMARY_BREAKPOINT = 720

        fun measure(
            windowWidth: Int,
            windowHeight: Int,
            bodyContentHeight: Float,
            choiceCount: Int,
            bodyScroll: Float = 0f,
            choicesScroll: Float = 0f,
            activityNavigation: Boolean = false,
        ): InteractionLayout {
            require(choiceCount >= 0) { "Choice count cannot be negative" }
            val width = windowWidth.coerceAtLeast(0).toFloat()
            val height = windowHeight.coerceAtLeast(0).toFloat()
            val choiceContentHeight = if (choiceCount == 0) 0f else
                PADDING * 2f + choiceCount * CHOICE_HEIGHT + (choiceCount - 1) * CHOICE_GAP
            val choicesHeight = min(height * 0.35f, choiceContentHeight)
            val choicesY = (height - PADDING - choicesHeight).coerceAtLeast(0f)
            val bodyY = (PADDING + HEADER + GAP).coerceAtMost(height)
            val bodyBottom = if (choicesHeight > 0f) choicesY - GAP else height - PADDING
            val bodyHeight = (bodyBottom - bodyY).coerceAtLeast(0f)
            val innerWidth = (width - PADDING * 2f).coerceAtLeast(0f)
            val hasSummary = windowWidth >= SUMMARY_BREAKPOINT
            val bodyWidth = if (hasSummary) ((innerWidth - GAP) * 0.70f).coerceAtLeast(0f) else innerWidth
            val summaryWidth = if (hasSummary) (innerWidth - GAP - bodyWidth).coerceAtLeast(0f) else 0f
            val body = UiRect(PADDING, bodyY, bodyWidth, bodyHeight)
            val summary = if (hasSummary) {
                UiRect(body.right + GAP, bodyY, summaryWidth, bodyHeight)
            } else {
                UiRect.Empty
            }
            val choicesViewport = UiRect(PADDING, choicesY, innerWidth, choicesHeight)
            val maxBodyScroll = max(0f, bodyContentHeight.coerceAtLeast(0f) - bodyHeight)
            val maxChoicesScroll = max(0f, choiceContentHeight - choicesHeight)
            val clampedChoicesScroll = choicesScroll.coerceIn(0f, maxChoicesScroll)
            val choiceWidth = (innerWidth - PADDING * 2f).coerceAtLeast(0f)
            val choiceRects = List(choiceCount) { index ->
                UiRect(
                    x = choicesViewport.x + PADDING,
                    y = choicesViewport.y + PADDING + index * (CHOICE_HEIGHT + CHOICE_GAP) - clampedChoicesScroll,
                    width = choiceWidth,
                    height = CHOICE_HEIGHT,
                )
            }
            return InteractionLayout(
                body = body,
                summary = summary,
                choicesViewport = choicesViewport,
                choiceRects = choiceRects,
                bodyScroll = bodyScroll.coerceIn(0f, maxBodyScroll),
                choicesScroll = clampedChoicesScroll,
                maxBodyScroll = maxBodyScroll,
                maxChoicesScroll = maxChoicesScroll,
                previousActivityRect = if (activityNavigation) {
                    UiRect((width - 120f).coerceAtLeast(0f), 18f, 44f, 44f)
                } else {
                    UiRect.Empty
                },
                nextActivityRect = if (activityNavigation) {
                    UiRect((width - 68f).coerceAtLeast(0f), 18f, 44f, 44f)
                } else {
                    UiRect.Empty
                },
            )
        }
    }
}
