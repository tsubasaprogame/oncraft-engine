package org.oncraft.ui.desktop.systemmap

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Красная мигающая надпись сверху по центру: почему действие невозможно
 * (решение 2026-10-21).
 *
 * Владелец проекта попросил не раздувать меню сканера причинами —
 * достаточно одной строки над HUD, которая сама гаснет через пару секунд.
 *
 * @param reason текст причины; `null` — надписи нет
 * @param eventKey номер показа: повторный вызов с тем же текстом
 *   перезапускает анимацию и таймер
 * @param onExpired вызывается, когда надпись погасла (сброс состояния)
 */
@Composable
internal fun ActionBlockBanner(
    reason: String?,
    eventKey: Int,
    onExpired: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (reason == null) return

    // Мигание: плавное 0.35..1.0, чтобы не рябило в глазах.
    val transition = rememberInfiniteTransition(label = "actionBlockPulse")
    val pulse by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "alpha",
    )

    // Самоисчезновение: 2.5 секунды на прочтение.
    LaunchedEffect(eventKey) {
        delay(2500)
        onExpired()
    }

    Text(
        text = reason,
        color = Color(0xFFFF5252),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .alpha(pulse)
            .background(Color(0xAA1A0A0A), RoundedCornerShape(8.dp))
            .border(1.dp, Color(0x88FF5252), RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}
