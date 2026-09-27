package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.i18n.Messages
import org.oncraft.quest.model.Location
import org.oncraft.quest.model.Transition

/**
 * Экран квеста.
 * Показывает текущую локацию, параметры, доступные переходы.
 */
@Composable
fun QuestScreen(
    questTitle: String,
    location: Location,
    availableTransitions: List<Transition>,
    parameters: Map<String, Any>,
    questStatus: String,
    onTransitionClick: (transitionId: String) -> Unit,
    onClose: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Top
        ) {
            SoundButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.close_quest"))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = questTitle,
                color = Color(0xFFFFD54F),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = messages.get("ui.quest_status", questStatus),
                color = when (questStatus) {
                    "ACTIVE" -> Color(0xFF4FC3F7)
                    "COMPLETED" -> Color(0xFF66BB6A)
                    "FAILED" -> Color(0xFFEF5350)
                    else -> Color(0xFF9E9E9E)
                },
                fontSize = 12.sp
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = location.title,
                color = Color(0xFFFFD54F),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = location.text,
                color = Color(0xFFE0E0E0),
                fontSize = 14.sp
            )
            if (parameters.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = messages.get("ui.parameters"),
                    color = Color(0xFFB0C4DE),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                parameters.forEach { (k, v) ->
                    Text(
                        text = "  $k = ${formatParam(v)}",
                        color = Color(0xFF9E9E9E),
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            if (location.terminal || availableTransitions.isEmpty()) {
                Text(
                    text = messages.get("ui.quest_end"),
                    color = Color(0xFF9E9E9E),
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                SoundButton(
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(messages.get("ui.close"))
                }
            } else {
                availableTransitions.forEachIndexed { idx, t ->
                    SoundButton(
                        onClick = { onTransitionClick(t.id) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text("${idx + 1}. ${t.text}", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/**
 * Форматирует параметры для отображения.
 * Убирает .0 у целых Double/Float (9.0 → 9).
 */
private fun formatParam(value: Any?): String = when (value) {
    null -> "null"
    is Double -> if (value == value.toLong().toDouble()) value.toLong().toString()
                 else value.toString()
    is Float -> if (value == value.toLong().toFloat()) value.toLong().toString()
                else value.toString()
    else -> value.toString()
}
