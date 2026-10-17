package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.stat.model.StatConfig

@Composable
fun QuestStatsBar(
    statConfig: StatConfig,
    questStats: Map<String, Int>,
    currentDay: Int,
    totalDays: Int,
    modifier: Modifier = Modifier
) {
    val parameters = statConfig.schema.activeParameters()
    val resources = statConfig.resources.resources

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF1A1F2E))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ── ДВИЖОК ──
        Text("── движок ──", color = Color(0xFF616161), fontSize = 11.sp)
        parameters.forEach { spec ->
            val value = questStats[spec.id.raw] ?: spec.start
            val threshold = spec.threshold ?: statConfig.schema.defaultThreshold
            StatRow(shortLabel(spec.id.raw), value, threshold)
        }

        Spacer(Modifier.padding(top = 4.dp))

        // ── РЕСУРСЫ ──
        Text("── ресурсы ──", color = Color(0xFF616161), fontSize = 11.sp)
        resources.forEach { spec ->
            val value = questStats[spec.id.raw] ?: spec.start
            val max = spec.max ?: 100
            StatRow(shortLabel(spec.id.raw), value, max)
        }

        if (currentDay >= 2) {
            Spacer(Modifier.padding(top = 8.dp))
            ProgressLabel(
                currentSum = parameters.sumOf { questStats[it.id.raw] ?: it.start },
                threshold = statConfig.schema.teamThreshold(1) ?: 240,
                currentDay = currentDay,
                totalDays = totalDays
            )
        }
    }
}

@Composable
private fun StatRow(label: String, value: Int, threshold: Int) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color(0xFF9E9E9E), fontSize = 12.sp)
        Row {
            Text(
                "$value", 
                color = if (value < threshold) Color(0xFFFFB74D) else Color.White, 
                fontSize = 13.sp, 
                fontWeight = FontWeight.Medium
            )
            Text(" / $threshold", color = Color.Gray, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ProgressLabel(
    currentSum: Int,
    threshold: Int,
    currentDay: Int,
    totalDays: Int
) {
    val expected = (currentDay.toFloat() / totalDays.toFloat()) * threshold
    val ratio = if (expected > 0f) currentSum / expected else 1f

    val (status, color) = when {
        ratio >= 0.95f -> "в графике" to Color(0xFF66BB6A)
        ratio >= 0.75f -> "отстаёшь" to Color(0xFFFFB74D)
        else -> "критично" to Color(0xFFEF5350)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Σ $currentSum / $threshold", color = Color(0xFF9E9E9E), fontSize = 11.sp)
        Text(status, color = color, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

private fun shortLabel(idRaw: String): String = when (idRaw) {
    "stability" -> "Стабильность"
    "speed" -> "Скорость"
    "compat" -> "Совместимость"
    "readability" -> "Читаемость"
    "autonomy" -> "Автономность"
    "throughput" -> "Пропускная"
    "energy" -> "Энергия"
    "burnout" -> "Выгорание"
    "bid" -> "Ставка"
    else -> idRaw
}
