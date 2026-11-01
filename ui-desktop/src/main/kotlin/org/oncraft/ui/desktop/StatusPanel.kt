package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.ActiveActivity

@Composable
fun StatusPanel(
    active: ActiveActivity?,
    currentDay: Int,
    modifier: Modifier = Modifier
) {
    val stab = active?.questStats?.get("stability") ?: 15
    val burnout = active?.questStats?.get("burnout") ?: 0
    val energy = active?.questStats?.get("energy") ?: 100

    val alerts = buildList {
        if (stab < 20) add("⚠ Стабильность критична ($stab/50)")
        if (burnout > 75) add("⚠ Выгорание растёт ($burnout/100)")
        if (energy < 20) add("⚠ Энергия на исходе ($energy)")
    }

    Column(modifier = modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("СТАТУС", color = Color(0xFF5C7C9E), fontSize = 12.sp)
        Text("День $currentDay", color = Color.White, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))

        if (alerts.isEmpty()) {
            Text("Система в норме.", color = Color(0xFF81C784), fontSize = 13.sp)
        } else {
            alerts.forEach {
                Text(it, color = Color(0xFFFFB74D), fontSize = 13.sp)
            }
        }
    }
}
