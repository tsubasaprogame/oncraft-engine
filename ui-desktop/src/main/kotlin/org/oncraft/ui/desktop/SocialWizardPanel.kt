package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialActionSpec
import org.oncraft.social.model.SocialConfig
import org.oncraft.social.model.SocialEffectTarget

sealed interface WizardStep {
    data object SelectTarget : WizardStep
    data class SelectAction(val targetId: String?) : WizardStep
    data class Confirm(val targetId: String?, val action: SocialActionSpec) : WizardStep
}

@Composable
fun SocialWizardPanel(
    socialConfig: SocialConfig,
    candidates: List<String>,
    isUsedToday: Boolean,
    currentEnergy: Int,
    currentBid: Int,
    onConfirm: (targetId: String?, action: SocialActionSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    var step by remember { mutableStateOf<WizardStep>(WizardStep.SelectTarget) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()) // Скролл на случай, если экран маленький
    ) {
        Text("СОЦИАЛЬНОЕ", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))

        if (isUsedToday) {
            Text("✓ использовано сегодня", color = Color(0xFF66BB6A), fontSize = 13.sp)
            return@Column
        }

        when (val current = step) {
            // ШАГ 1: ВЫБОР БОТА (или Молчания)
            is WizardStep.SelectTarget -> {
                Text("Кому пишешь?", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                
                // Список ботов
                // TD-220: в кнопке — ИМЯ, а не внутренний bot_1/2/3.
                // Раньше тикер показывал bot_1, игрок не понимал, кто это.
                candidates.forEach { botId ->
                    val displayName = BotNames.display(botId)
                    SoundButton(
                        onClick = { step = WizardStep.SelectAction(botId) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                            Text(displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(botProfile(botId), color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                }

                // ВЫНОСИМ "МОЛЧАТЬ" СЮДА
                val silentAction = socialConfig.schema.findAction(SocialActionId.SILENT)
                if (silentAction != null) {
                    Spacer(Modifier.height(8.dp))
                    SoundButton(
                        onClick = { step = WizardStep.Confirm(null, silentAction) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                            Text(silentAction.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("0 E | 0 💰 | ничего не делать", color = Color.LightGray, fontSize = 11.sp)
                        }
                    }
                }
            }

            // ШАГ 2: ВЫБОР ДЕЙСТВИЯ (без Молчания, оно уже выбрано)
            is WizardStep.SelectAction -> {
                Text(
                    "Что делаешь с ${current.targetId?.let { BotNames.display(it) } ?: "—"}?",
                    color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                
                socialConfig.schema.ordered()
                    .filter { it.id != SocialActionId.SILENT } // Убираем Молчание из этого списка
                    .forEach { action ->
                        // TD-139: проверяем ВСЕ расходуемые ресурсы, не только энергию.
                        // У help это energy -15 + bid -5.
                        val energyCost = action.cost.deltas
                            .find { it.id.raw == "energy" }?.amount?.let { -it } ?: 0
                        val bidCost = action.cost.deltas
                            .find { it.id.raw == "bid" }?.amount?.let { -it } ?: 0
                        val canAfford = currentEnergy >= energyCost && currentBid >= bidCost

                        SoundButton(
                            onClick = { if (canAfford) step = WizardStep.Confirm(current.targetId, action) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalAlignment = Alignment.Start
                            ) {
                                Text(action.name, color = if (canAfford) Color.White else Color.Gray, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Row {
                                    Text(
                                        text = formatActionDetails(action),
                                        color = if (canAfford) Color(0xFF9E9E9E) else Color(0xFFEF5350),
                                        fontSize = 11.sp
                                    )
                                    if (!canAfford) {
                                        Text(
                                            text = " · НЕ ХВАТАЕТ",
                                            color = Color(0xFFEF5350),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                
                // Кнопка Назад (в едином фиолетовом стиле)
                SoundButton(
                    onClick = { step = WizardStep.SelectTarget },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                ) {
                    Text("← Назад", color = Color.White, fontSize = 13.sp)
                }
            }

            // ШАГ 3: ПОДТВЕРЖДЕНИЕ
            is WizardStep.Confirm -> {
                Text("Подтвердить:", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                Text("Цель: ${current.targetId?.let { BotNames.display(it) } ?: "—"}", color = Color.LightGray, fontSize = 12.sp)
                Text("Действие: ${current.action.name}", color = Color.LightGray, fontSize = 12.sp)
                
                val details = formatActionDetails(current.action)
                if (details.isNotEmpty()) {
                    Text(
                        text = details,
                        color = Color(0xFFFFB74D),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp, bottom = 12.dp)
                    )
                }
                
                SoundButton(
                    onClick = {
                        onConfirm(current.targetId, current.action)
                        step = WizardStep.SelectTarget
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Подтвердить", color = Color.White)
                }
                
                // Отмена тоже фиолетовая
                SoundButton(
                    onClick = { 
                        // Если это было "Молчать" (без цели), возвращаем на шаг 1. Иначе на шаг 2.
                        if (current.targetId == null) step = WizardStep.SelectTarget 
                        else step = WizardStep.SelectAction(current.targetId)
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Text("Отмена", color = Color.White)
                }
            }
        }
    }
}

fun formatActionDetails(action: SocialActionSpec): String {
    val costs = action.cost.deltas.joinToString(", ") { delta ->
        val icon = when (delta.id.raw) {
            "energy" -> "E"
            "bid" -> "💰"
            "burnout" -> "🔥"
            else -> delta.id.raw
        }
        if (delta.amount < 0) "${delta.amount}$icon" else "+${delta.amount}$icon"
    }

    val effects = action.effects.joinToString(", ") { eff ->
        val target = if (eff.target == SocialEffectTarget.SELF) "мне" else "ему"
        val value = if (eff.isFixed) {
            if (eff.minAmount >= 0) "+${eff.minAmount}" else "${eff.minAmount}"
        } else {
            "${eff.minAmount}..${eff.maxAmount}"
        }
        "$value $target"
    }

    val parts = mutableListOf<String>()
    if (costs.isNotEmpty()) parts.add(costs)
    if (effects.isNotEmpty()) parts.add(effects)
    
    return if (parts.isEmpty()) "" else parts.joinToString(" | ")
}

private fun botProfile(botId: String): String = when (botId) {
    "bot_1" -> "быстрый, нестабильный"
    "bot_2" -> "стабильный, медленный"
    "bot_3" -> "автономный, параноик"
    else -> "неизвестный разработчик"
}
