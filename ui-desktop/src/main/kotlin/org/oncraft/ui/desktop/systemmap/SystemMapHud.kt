package org.oncraft.ui.desktop.systemmap

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.RmbMenuItem
import androidx.compose.ui.unit.sp

/**
 * TD-74 Шов 2: HUD-оверлеи экрана системы. Вынесено из SystemMapView.
 *
 * Оверлеи рисуются ПОСЛЕ Canvas, поэтому получают собственные обработчики
 * тапов и не перекрываются картой. Все данные приходят параметрами,
 * результат отдаётся колбэками — компонент не знает про pointerInput карты.
 */

/**
 * TD-65 §2: радиальное RMB-меню. Открывается по ПКМ (см. SystemMapView).
 *
 * @param anchor точка открытия в экранных пикселях
 * @param items пункты меню (подпись + действие)
 * @param onItemSelected вызывается после выполнения действия — закрыть меню
 */
@Composable
internal fun RmbMenu(
    anchor: Offset,
    items: List<RmbMenuItem>,
    widthPx: Float,
    heightPx: Float,
    onItemSelected: () -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 12.dp.toPx() }
    val itemWidth = with(density) { 150.dp.toPx() }

    // Реальный размер меню; до первого замера — консервативная оценка,
    // иначе переворот не сработает на первом кадре и фон уедет за экран.
    // Реальная высота пункта = text(12.sp ~ 17px) + padding(5.dp * 2) ~= 27dp,
    // плюс padding колонки (4.dp * 2) и border (1.dp * 2). Берём с запасом.
    val sizeState = remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
    val menuSize = sizeState.value
    val itemFullH = with(density) { 30.dp.toPx() }
    val columnChrome = with(density) { 12.dp.toPx() }
    val measuredH = menuSize.height.toFloat()
    val mh = if (measuredH > 0f) measuredH else items.size * itemFullH + columnChrome
    val realW = if (menuSize.width > 0) menuSize.width.toFloat() else itemWidth

    var mx = anchor.x + gapPx
    var my = anchor.y + gapPx
    // Правый край — переворачиваем влево.
    if (mx + realW > widthPx) mx = anchor.x - realW - gapPx
    // Жёсткий клэмп в границы вьюпорта.
    mx = mx.coerceIn(0f, (widthPx - realW).coerceAtLeast(0f))
    // Нижний край — переворачиваем вверх.
    if (my + mh > heightPx) my = anchor.y - mh - gapPx
    // Верхний край — прижимаем внутрь.
    my = my.coerceIn(0f, (heightPx - mh).coerceAtLeast(0f))

    Column(
        modifier = Modifier
            .offset { IntOffset(mx.toInt(), my.toInt()) }
            .onSizeChanged { sizeState.value = it }
            .width(with(density) { 150.dp })
            .background(Color(0xF0101828), RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFF3A4A63), RoundedCornerShape(6.dp))
            .padding(vertical = 4.dp)
    ) {
        items.forEach { item ->
            // TD-65 §2: подсветка пункта при наведении.
            val itemInteraction = remember(item.label) { MutableInteractionSource() }
            val itemHovered by itemInteraction.collectIsHoveredAsState()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (itemHovered) Color(0xFF2A3A55) else Color.Transparent)
                    .hoverable(itemInteraction)
                    .pointerInput(item.label, anchor) {
                        detectTapGestures(
                            onTap = {
                                if (item.enabled) {
                                    item.action()
                                }
                                onItemSelected()
                            }
                        )
                    }
            ) {
                Text(
                    text = if (item.disabledReason != null) "${item.label} (${item.disabledReason})"
                           else item.label,
                    color = if (itemHovered) Color(0xFFFFFFFF) else if (item.enabled) Color(0xFFE0E6F0) else Color(0xFF607080),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
    }
}

/**
 * TD-65 §2.5: hover-тултип. Рисуется поверх карты, у краёв переворачивается внутрь.
 * Смещение +15px вправо-вниз от курсора (спека §2.5).
 */
@Composable
internal fun HoverTooltip(
    anchor: Offset,
    text: String,
    widthPx: Float,
    heightPx: Float,
) {
    val density = LocalDensity.current
    val sizeState = remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
    val tooltipSize = sizeState.value

    val gapPx = with(density) { 15.dp.toPx() }
    var x = anchor.x + gapPx
    var y = anchor.y + gapPx
    // Переворот у краёв: если не помещается — отзеркалить в другую сторону.
    val tw = tooltipSize.width.toFloat()
    val th = tooltipSize.height.toFloat()
    if (tw > 0f && x + tw > widthPx) x = anchor.x - tw - gapPx
    if (th > 0f && y + th > heightPx) y = anchor.y - th - gapPx
    x = x.coerceAtLeast(0f)
    y = y.coerceAtLeast(0f)

    Box(
        modifier = Modifier
            .offset { IntOffset(x.toInt(), y.toInt()) }
            .background(Color(0xE6101828), RoundedCornerShape(4.dp))
            .border(1.dp, Color(0xFF3A4A63), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .onSizeChanged { sizeState.value = it }
    ) {
        Text(
            text = text,
            color = Color(0xFFE0E6F0),
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}
