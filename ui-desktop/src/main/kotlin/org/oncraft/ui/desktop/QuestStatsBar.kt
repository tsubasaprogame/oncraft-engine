package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.stat.model.StatConfig

@Composable
fun QuestStatsBar(
    active: ActiveActivity?,
    statConfig: StatConfig,
    currentDay: Int,
    modifier: Modifier = Modifier
) {
    val parameters = statConfig.schema.activeParameters()
    val resources = statConfig.resources.resources
    val questStats = active?.questStats ?: emptyMap()

    // Считаем алерты
    val stab = questStats["stability"] ?: 15
    val burnout = questStats["burnout"] ?: 0
    val energy = questStats["energy"] ?: 100
    val alerts = buildList {
        if (stab < 20) add("⚠ Стабильность критична ($stab/50)")
        if (burnout > 75) add("⚠ Выгорание растёт ($burnout/100)")
        if (energy < 20) add("⚠ Энергия на исходе ($energy)")
    }

    Column(
        modifier = modifier
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // ── СТАТУС ──
        Text("СТАТУС", color = Color(0xFF5C7C9E), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        Text("День $currentDay", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        
        if (alerts.isEmpty()) {
            Text("Система в норме.", color = Color(0xFF81C784), fontSize = 12.sp)
        } else {
            alerts.forEach { Text(it, color = Color(0xFFFFB74D), fontSize = 12.sp) }
        }

        Spacer(Modifier.height(4.dp))

        // ── ДВИЖОК ──
        Text("── движок ──", color = Color(0xFF616161), fontSize = 11.sp)
        parameters.forEach { spec ->
            StatRow(shortLabel(spec.id.raw), questStats[spec.id.raw] ?: spec.start, spec.threshold ?: 50)
        }

        Spacer(Modifier.padding(top = 2.dp))

        // ── РЕСУРСЫ ──
        Text("── ресурсы ──", color = Color(0xFF616161), fontSize = 11.sp)
        resources.forEach { spec ->
            StatRow(shortLabel(spec.id.raw), questStats[spec.id.raw] ?: spec.start, spec.max ?: 100)
        }

        Spacer(Modifier.padding(top = 2.dp))

        // ── ИНВЕНТАРЬ ──
        Text("── инвентарь ──", color = Color(0xFF616161), fontSize = 11.sp)
        // ActiveActivity не хранит инвентарь — заглушка
        Text("(пусто)", color = Color.DarkGray, fontSize = 11.sp)

        Spacer(Modifier.padding(top = 4.dp))
        val currentSum = parameters.sumOf { questStats[it.id.raw] ?: it.start }
        val threshold = statConfig.schema.teamThreshold(1) ?: 240
        Text("Σ $currentSum / $threshold", color = Color(0xFF9E9E9E), fontSize = 11.sp)
    }
}

@Composable
private fun StatRow(label: String, value: Int, max: Int) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color(0xFF9E9E9E), fontSize = 12.sp)
        Text("$value / $max", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private fun shortLabel(idRaw: String): String = when (idRaw) {
    "stability" -> "Стабильность"; "speed" -> "Скорость"; "compat" -> "Совместимость"
    "energy" -> "Энергия"; "burnout" -> "Выгорание"; "bid" -> "Ставка"
    else -> idRaw
}
