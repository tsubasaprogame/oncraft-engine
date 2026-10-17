package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.social.model.SocialActionSpec
import org.oncraft.social.model.SocialConfig
import org.oncraft.stat.model.StatConfig

sealed interface WizardStep {
    data object SelectTarget : WizardStep
    data class SelectAction(val targetId: String?) : WizardStep
    data class Confirm(val targetId: String?, val action: SocialActionSpec) : WizardStep
}

@Composable
fun SocialWizardPanel(
    socialConfig: SocialConfig,
    statConfig: StatConfig,
    candidates: List<String>,
    isUsedToday: Boolean,
    currentEnergy: Int,
    onConfirm: (targetId: String?, action: SocialActionSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    var step by remember { mutableStateOf<WizardStep>(WizardStep.SelectTarget) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            "СОЦИАЛЬНОЕ",
            color = Color.Gray, fontSize = 12.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        if (isUsedToday) {
            Text("✓ использовано сегодня", color = Color(0xFF66BB6A), fontSize = 13.sp)
            return@Column
        }

        when (val current = step) {
            is WizardStep.SelectTarget -> {
                Text("Кому пишешь?", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                candidates.forEach { botId ->
                    val profile = botProfile(botId)
                    SoundButton(
                        onClick = { step = WizardStep.SelectAction(botId) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(botId, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(profile, color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                }
            }

            is WizardStep.SelectAction -> {
                Text("Что делаешь с ${current.targetId ?: "всеми"}?", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                socialConfig.schema.actions.sortedBy { it.displayOrder }.forEach { action ->
                    val cost = action.cost.deltas.find { it.id.raw == "energy" }?.amount?.times(-1) ?: 0
                    val canAfford = currentEnergy >= cost
                    SoundButton(
                        onClick = { if (canAfford) step = WizardStep.Confirm(current.targetId, action) },
                        enabled = canAfford,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(action.name, color = if (canAfford) Color.White else Color.Gray)
                    }
                }
                SoundButton(
                    onClick = { step = WizardStep.SelectTarget },
                    modifier = Modifier.padding(top = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors()
                ) {
                    Text("← Назад", color = Color.Gray)
                }
            }

            is WizardStep.Confirm -> {
                Text("Подтвердить:", color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                Text("Цель: ${current.targetId ?: "—"}", color = Color.LightGray, fontSize = 13.sp)
                Text("Действие: ${current.action.name}", color = Color.LightGray, fontSize = 13.sp)
                
                Spacer(Modifier.height(16.dp))
                
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoundButton(
                        onClick = {
                            onConfirm(current.targetId, current.action)
                            // Сброс произойдёт автоматически, когда isUsedToday станет true.
                            // Если произойдёт ошибка, игрок останется на экране подтверждения.
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Подтвердить", color = Color.White)
                    }
                    SoundButton(
                        onClick = { step = WizardStep.SelectAction(current.targetId) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors()
                    ) {
                        Text("Отмена", color = Color.Gray)
                    }
                }
            }
        }
    }
}

private fun botProfile(botId: String): String = when (botId) {
    "bot_1" -> "k0s: быстрый, нестабильный"
    "bot_2" -> "mur1: стабильный, медленный"
    "bot_3" -> "gr1m: автономный, параноик"
    else -> "неизвестный разработчик"
}
