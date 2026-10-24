package org.oncraft.ui.desktop.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.oncraft.ui.desktop.render.AssetLoader

/**
 * Экран-прототип текстурного 2.5D: спрайт натянут на гранёный силуэт.
 *
 * Не подключён к навигации — это проверка гипотезы, а не игровой экран.
 * Владелец смотрит результат через `build/texture-preview.png`,
 * который снимает `TexturedModelUiTest`.
 *
 * Автоповорот 0→360 за 6 секунд: на неподвижной картинке не видно,
 * работает ли `drawVertices` с реальным поворотом.
 */
@Composable
internal fun TexturePreviewScreen(modifier: Modifier = Modifier) {
    val colors = appColors
    val image = remember { AssetLoader.load("ships/hull_mk1.png") }
    val model = remember { shipTexturedModel() }

    val transition = rememberInfiniteTransition(label = "textureSpin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing),
        ),
        label = "angle",
    )

    Box(
        modifier = modifier.fillMaxSize().background(colors.void),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Canvas(Modifier.size(320.dp)) {
                if (image != null) {
                    drawTexturedModel(
                        image = image,
                        model = model,
                        angleRad = Math.toRadians(angle.toDouble()).toFloat(),
                        size = size.minDimension,
                    )
                }
                // Оси для контроля вписывания: без них не видно, центрирована ли модель.
                drawLine(
                    color = colors.neon.copy(alpha = 0.2f),
                    start = androidx.compose.ui.geometry.Offset(size.width / 2f, 0f),
                    end = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height),
                    strokeWidth = 1f,
                )
                drawLine(
                    color = colors.neon.copy(alpha = 0.2f),
                    start = androidx.compose.ui.geometry.Offset(0f, size.height / 2f),
                    end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2f),
                    strokeWidth = 1f,
                )
            }
            Text(
                text = if (image == null) "sprite not loaded" else "drawVertices · hull_mk1",
                color = if (image == null) Color(0xFFE06C75) else Color(0xFF8FA6BF),
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}
