package org.oncraft.ui.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import org.oncraft.audio.AudioEngine
import org.oncraft.ui.desktop.theme.appColors

/**
 * c.9.6: Button с hover-эффектом (подсветка + scale) и звуком клика.
 * Заменяет material3.Button там, где нужен фидбек.
 *
 * ## Цвета по умолчанию — фиолетовые
 *
 * Раньше бралось `ButtonDefaults.buttonColors()`, а `primary` в теме — неон
 * (голубой). Владелец: «резко голубой режет глаза». Теперь фон и текст
 * берутся из `AppColors.button/onButton`; голубой остался только акцентом
 * для hover и выбора в сетках.
 *
 * дефолт считается **внутри** функции: `appColors` — composition-local,
 * в значении параметра его не прочитать.
 */
@Composable
fun SoundButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val palette = appColors
    val actualColors = colors ?: ButtonDefaults.buttonColors(
        // Hover осветляет фон, а не меняет его на неон: голубой акцент
        // остаётся за сетками и вкладками.
        containerColor = if (hovered && enabled) palette.buttonHover else palette.button,
        contentColor = palette.onButton,
        disabledContainerColor = palette.line,
        disabledContentColor = palette.textLo,
    )

    val scale by animateFloatAsState(
        targetValue = if (hovered && enabled) 1.04f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "buttonHoverScale"
    )

    Button(
        onClick = {
            AudioEngine.play("audio/ui/click.wav")
            onClick()
        },
        modifier = modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        enabled = enabled,
        colors = actualColors,
        contentPadding = contentPadding,
        interactionSource = interaction,
        content = content
    )
}
