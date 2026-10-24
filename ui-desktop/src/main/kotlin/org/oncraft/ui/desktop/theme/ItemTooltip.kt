package org.oncraft.ui.desktop.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay

/**
 * Всплывающая подсказка предмета (дизайн-док §3).
 *
 * ## Три требования, без которых это ломается
 *
 * 1. **`focusable = false`.** Иначе `Popup` забирает фокус и клик по слоту
 *    проваливается в пустоту — игрок наводит мышь, тултип открывается,
 *    а покупка не срабатывает.
 * 2. **Задержка 300 мс.** Без неё тултип мигает при быстром проносе мыши
 *    по сетке из двадцати четырёх ячеек.
 * 3. **Переворот у края окна.** Тултип справа от последнего столбца
 *    вылез бы за границу и обрезался.
 */
@Composable
fun ItemTooltip(
    title: String,
    subtitle: String?,
    description: String?,
    groups: List<StatGroup>,
    anchor: DpOffset,
    modifier: Modifier = Modifier,
    warning: String? = null,
    width: Dp = 280.dp,
    visible: Boolean = true,
) {
    if (!visible) return

    val colors = appColors
    val typography = appTypography

    // Задержка и fade: тултип не появляется мгновенно и не «щёлкает».
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(title) {
        delay(300)
        alpha.animateTo(1f, tween(120))
    }

    Popup(
        popupPositionProvider = remember(anchor) {
            SideFlipPositionProvider(anchor = anchor)
        },
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            clippingEnabled = false,
        ),
    ) {
        Column(
            modifier = modifier
                .widthIn(min = width, max = width)
                .graphicsLayer { this.alpha = alpha.value }
                // Фон с тенью: чёрная подложка alpha .55 вместо shadow(),
                // который на Desktop прямоугольный и дорогой.
                .drawBehind {
                    drawRect(
                        color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f),
                        topLeft = androidx.compose.ui.geometry.Offset(2.dp.toPx(), 3.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(size.width, size.height),
                    )
                }
                .background(colors.panel)
                .neonBorder(
                    shape = androidx.compose.ui.graphics.RectangleShape,
                    color = colors.lineStrong,
                    width = 1.dp,
                    glow = 0.dp,
                )
                .padding(12.dp),
        ) {
            Text(title, style = typography.sectionTitle, color = colors.neon)
            if (subtitle != null) {
                Text(subtitle, style = typography.caption, color = colors.textMid)
            }

            if (description != null) {
                Spacer(Modifier.height(8.dp))
                Text(description, style = typography.description, color = colors.textHi)
            }

            if (groups.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                StatGrid(groups)
            }

            if (warning != null) {
                Spacer(Modifier.height(8.dp))
                Text(warning, style = typography.caption, color = colors.danger)
            }
        }
    }
}

/**
 * Позиция тултипа: справа от якоря, а если не влезает — слева.
 *
 * Вертикально центрируется по якорю, но прижимается к границам окна:
 * иначе у верхнего края подсказка уходила бы за экран и обрезалась.
 */
private class SideFlipPositionProvider(
    private val anchor: DpOffset,
    private val gap: Dp = 12.dp,
) : PopupPositionProvider {

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val gapPx = gap.value.toInt()

        // координаты якоря в пикселях берём из anchorBounds самого слота
        val anchorLeft = anchorBounds.left
        val anchorTop = anchorBounds.top
        val anchorWidth = anchorBounds.width
        val anchorHeight = anchorBounds.height

        val rightEdge = anchorLeft + anchorWidth + gapPx + popupContentSize.width
        val x = if (rightEdge <= windowSize.width) {
            anchorLeft + anchorWidth + gapPx
        } else {
            (anchorLeft - gapPx - popupContentSize.width).coerceAtLeast(0)
        }

        val centeredY = anchorTop + (anchorHeight - popupContentSize.height) / 2
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val y = centeredY.coerceIn(0, maxY)

        return IntOffset(x, y)
    }
}
