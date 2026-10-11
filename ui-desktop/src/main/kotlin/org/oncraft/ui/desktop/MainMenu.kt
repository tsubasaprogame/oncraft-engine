package org.oncraft.ui.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import org.oncraft.i18n.Messages
import org.oncraft.ui.desktop.render.AssetResolver

/**
 * c.9.1: главное меню.
 * Play / Continue / Settings / Exit. Фон — galaxy, версия в углу.
 * TD-83: Save / Load кнопки.
 */
@Composable
fun MainMenu(
    messages: Messages,
    hasSave: Boolean,
    onPlay: () -> Unit,
    onContinue: () -> Unit,
    onSettings: () -> Unit,
    onExit: () -> Unit,
    onSave: () -> Unit = {},
    onLoad: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        // Фон — галактика с ken-burns (медленное зум + панорама).
        val bg = AssetResolver.resolveByConvention("galaxy", "backgrounds/%s.jpg")
        if (bg != null) {
            val kb = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                while (true) {
                    kb.animateTo(1f, tween(durationMillis = 30000, easing = LinearEasing))
                    kb.animateTo(0f, tween(durationMillis = 30000, easing = LinearEasing))
                }
            }
            val p = kb.value
            Image(
                bitmap = bg,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // scale 1.0 → 1.10
                        val s = 1f + p * 0.10f
                        scaleX = s
                        scaleY = s
                        // панорама: сдвиг на 3% от размера
                        translationX = -p * 40f
                        translationY = -p * 20f
                    },
                contentScale = ContentScale.Crop
            )
            Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        }

        // Контент по центру.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = messages.get("menu.title"),
                color = Color(0xFFFFD54F),
                fontSize = 64.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = messages.get("menu.subtitle"),
                color = Color(0xFFB0C4DE),
                fontSize = 16.sp
            )
            Spacer(Modifier.height(48.dp))

            if (hasSave) {
                MenuButton(
                    label = messages.get("menu.continue"),
                    onClick = onContinue,
                    primary = true
                )
                Spacer(Modifier.height(12.dp))
            }
            MenuButton(
                label = messages.get("menu.play"),
                onClick = onPlay,
                primary = !hasSave
            )
            Spacer(Modifier.height(12.dp))

            // TD-83: Save / Load кнопки
            MenuButton(
                label = "Save",
                onClick = onSave,
                primary = false
            )
            Spacer(Modifier.height(12.dp))
            MenuButton(
                label = "Load",
                onClick = onLoad,
                primary = false,
                enabled = hasSave
            )
            Spacer(Modifier.height(12.dp))

            MenuButton(
                label = messages.get("menu.settings"),
                onClick = onSettings,
                primary = false
            )
            Spacer(Modifier.height(12.dp))
            MenuButton(
                label = messages.get("menu.exit"),
                onClick = onExit,
                primary = false
            )
        }

        // Версия в углу.
        Text(
            text = "${messages.get("menu.version")}: 0.1.0",
            color = Color(0xFF616161),
            fontSize = 11.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
        )
    }
}

@Composable
private fun MenuButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean,
    enabled: Boolean = true
) {
    SoundButton(
        onClick = onClick,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (primary) Color(0xFF6A5AE0) else Color(0x44FFFFFF)
        ),
        enabled = enabled
    ) {
        Box(
            modifier = Modifier.width(240.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (enabled) Color.White else Color.Gray,
                fontSize = 18.sp,
                fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal
            )
        }
    }
}
