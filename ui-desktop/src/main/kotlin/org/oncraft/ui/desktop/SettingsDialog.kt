package org.oncraft.ui.desktop

import androidx.compose.foundation.background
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
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun LanguageChip(label: String, selected: Boolean, onClick: () -> Unit) {
    SoundButton(
        onClick = onClick,
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF6A5AE0) else Color(0x33FFFFFF)
        )
    ) {
        Text(
            text = label,
            color = Color.White,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
