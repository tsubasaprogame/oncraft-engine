package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.audio.AudioEngine
import org.oncraft.core.settings.AppSettings
import org.oncraft.i18n.Messages

/**
 * c.8.2: диалог настроек — звук + язык.
 * Используется и в главном меню, и в HUD (шестерёнка).
 */
@Composable
fun SettingsDialog(
    settings: AppSettings,
    currentLanguage: String,
    messages: Messages,
    onSettingsChange: (AppSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .background(Color(0xFF1A1F2E), RoundedCornerShape(12.dp))
                .padding(24.dp)
                // Блокируем клики по фону — не закрываем при клике внутри.
                .pointerInput(Unit) { detectTapGestures { /* ничего */ } }
        ) {
            Text(
                text = messages.get("ui.settings"),
                color = Color(0xFFFFD54F),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(20.dp))

            // Master
            VolumeSlider(
                label = messages.get("ui.volume_master"),
                value = settings.masterVolume,
                onValueChange = { v ->
                    AudioEngine.masterVolume = v
                    AudioEngine.applyVolumesLive()
                    onSettingsChange(settings.copy(masterVolume = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(14.dp))

            // Music (space)
            VolumeSlider(
                label = messages.get("ui.volume_music_space"),
                value = settings.musicSpaceVolume,
                onValueChange = { v ->
                    AudioEngine.musicSpaceVolume = v
                    AudioEngine.applyVolumesLive()
                    onSettingsChange(settings.copy(musicSpaceVolume = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(14.dp))

            // Music (planets)
            VolumeSlider(
                label = messages.get("ui.volume_music_planet"),
                value = settings.musicPlanetVolume,
                onValueChange = { v ->
                    AudioEngine.musicPlanetVolume = v
                    AudioEngine.applyVolumesLive()
                    onSettingsChange(settings.copy(musicPlanetVolume = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(14.dp))

            // Interface
            VolumeSlider(
                label = messages.get("ui.volume_ui"),
                value = settings.uiVolume,
                onValueChange = { v ->
                    AudioEngine.uiVolume = v
                    AudioEngine.applyVolumesLive()
                    onSettingsChange(settings.copy(uiVolume = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(14.dp))

            // Combat
            VolumeSlider(
                label = messages.get("ui.volume_combat"),
                value = settings.combatVolume,
                onValueChange = { v ->
                    AudioEngine.combatVolume = v
                    AudioEngine.applyVolumesLive()
                    onSettingsChange(settings.copy(combatVolume = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(20.dp))

            // TD-213: задержка реплик бота (мс)
            Text(
                text = messages.get("ui.bot_message_delay"),
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(4.dp))
            BotMessageDelaySlider(
                value = settings.botMessageDelayMs,
                onValueChange = { v ->
                    onSettingsChange(settings.copy(botMessageDelayMs = v))
                },
                onValueChangeFinished = {
                    AudioEngine.play("audio/ui/click.wav")
                }
            )
            Spacer(Modifier.height(20.dp))

            // Язык
            Text(
                text = messages.get("ui.language"),
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguageChip("EN", currentLanguage == "en") {
                    onSettingsChange(settings.copy(language = "en"))
                }
                LanguageChip("RU", currentLanguage == "ru") {
                    onSettingsChange(settings.copy(language = "ru"))
                }
            }

            // TD-22-module-mass: режим перегруза массы.
            Text(
                "Масса: перегруз",
                color = Color(0xFFB0BEC5),
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverloadModeChip(
                    label = "Строгий",
                    selected = settings.overloadMode == "strict",
                    onClick = { onSettingsChange(settings.copy(overloadMode = "strict")) }
                )
                OverloadModeChip(
                    label = "По корпусу",
                    selected = settings.overloadMode == "hull",
                    onClick = { onSettingsChange(settings.copy(overloadMode = "hull")) }
                )
                OverloadModeChip(
                    label = "Свободный",
                    selected = settings.overloadMode == "free",
                    onClick = { onSettingsChange(settings.copy(overloadMode = "free")) }
                )
            }

            // TD-22-quest-corelib: debug-панель для резолверов.
            Text(
                "Debug-панель",
                color = Color(0xFFB0BEC5),
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                val checked = settings.debugMode
                val color = if (checked) Color(0xFF4CAF50) else Color(0xFF757575)
                Box(
                    modifier = Modifier
                        .width(32.dp)
                        .height(20.dp)
                        .background(color, RoundedCornerShape(10.dp))
                        .clickable { onSettingsChange(settings.copy(debugMode = !checked)) }
                        .padding(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White, RoundedCornerShape(8.dp))
                            .align(Alignment.CenterStart)
                            .offset(x = if (checked) 10.dp else 0.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    if (checked) "ВКЛ" else "ВЫКЛ",
                    color = Color(0xFF90A4AE),
                    fontSize = 12.sp,
                )
            }

            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                SoundButton(onClick = onClose) {
                    Text(messages.get("ui.close"))
                }
            }
        }
    }
}

@Composable
private fun OverloadModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) Color(0xFF7E57C2) else Color(0xFF1E293B)
    val fg = if (selected) Color.White else Color(0xFF90A4AE)
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, color = fg, fontSize = 13.sp)
    }
}

@Composable
private fun VolumeSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = Color(0xFFB0C4DE), fontSize = 13.sp)
            Text("${(value * 100).toInt()}%", color = Color(0xFFB0C4DE), fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..1f,
            modifier = Modifier.fillMaxWidth(            )
        )
    }
}

/**
 * TD-213: слайдер задержки реплик бота.
 * Диапазон 0–3000 мс, шаг 100.
 */
@Composable
private fun BotMessageDelaySlider(
    value: Long,
    onValueChange: (Long) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Задержка бота", color = Color(0xFFB0C4DE), fontSize = 13.sp)
            Text("${value} мс", color = Color(0xFFB0C4DE), fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange((it / 100).toLong() * 100) },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..3000f,
            steps = 29, // 0, 100, 200, ..., 3000
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun LanguageChip(label: String, selected: Boolean, onClick: () -> Unit) {
    SoundButton(
        onClick = onClick,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            // Выбранная — насыщенный фиолетовый, остальные — приглушённая
            // подложка того же ряда: ряд кнопок остаётся однородным.
            containerColor = if (selected) Color(0xFF6B4FBB) else Color(0x33FFFFFF),
            contentColor = Color.White,
        )
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
