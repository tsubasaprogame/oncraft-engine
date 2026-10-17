package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId

private data class BotContribution(
    val botId: String,
    val profile: String,
    val stats: Map<String, Int>,
    val total: Int,
    val verdict: String,
    val verdictColor: Color
)

@Composable
fun TeamDebriefPanel(
    botStats: Map<String, Map<String, Int>>,
    statConfig: StatConfig,
    modifier: Modifier = Modifier
) {
    val botIds = listOf("bot_1", "bot_2", "bot_3")
    val parameters = statConfig.schema.activeParameters()

    val contributions = botIds.map { botId ->
        val stats = botStats[botId] ?: emptyMap()
        val values = parameters.associate { p ->
            p.id.raw to (stats[p.id.raw] ?: p.start)
        }
        val total = values.values.sum()
        val avg = if (values.isEmpty()) 0 else total / values.size

        val (verdict, color) = when {
            avg >= 35 -> "тянул команду" to Color(0xFF66BB6A)
            avg >= 20 -> "работал ровно" to Color(0xFFFFD54F)
            avg >= 10 -> "отставал" to Color(0xFFFFB74D)
            else -> "почти не вложился" to Color(0xFFEF5350)
        }

        BotContribution(
            botId = botId,
            profile = botProfile(botId),
            stats = values,
            total = total,
            verdict = verdict,
            verdictColor = color
        )
    }

    val teamSum = contributions.sumOf { it.total }

    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "── ФИНАЛЬНАЯ СБОРКА ──",
            color = Color(0xFFFFD54F),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Каждый прислал свои коммиты. Ты объединяешь код.",
            color = Color.LightGray,
            fontSize = 13.sp
        )

        Spacer(Modifier.height(8.dp))

        contributions.forEach { c ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1A1F2E))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(c.botId, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(c.profile, color = Color.Gray, fontSize = 11.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Σ ${c.total}", color = Color.White, fontSize = 14.sp)
                        Text(c.verdict, color = c.verdictColor, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    c.stats.forEach { (statId, value) ->
                        val spec = statConfig.schema.findParameter(StatId(statId))
                        val label = spec?.name ?: statId
                        val color = when {
                            value >= 40 -> Color(0xFF66BB6A)
                            value >= 20 -> Color(0xFFFFD54F)
                            value >= 10 -> Color(0xFFFFB74D)
                            else -> Color(0xFFEF5350)
                        }
                        Text(
                            "$label: $value",
                            color = color,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Команда:", color = Color.LightGray, fontSize = 14.sp)
            Text("Σ $teamSum", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun botProfile(botId: String): String = when (botId) {
    "bot_1" -> "k0s — быстрый, нестабильный"
    "bot_2" -> "mur1 — стабильный, медленный"
    "bot_3" -> "gr1m — автономный, параноик"
    else -> "неизвестный разработчик"
}
