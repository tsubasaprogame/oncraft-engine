package org.oncraft.ui.desktop.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.ObjectiveSpec
import org.oncraft.activity.model.ObjectiveType
import org.oncraft.activity.model.QuestStage

/**
 * ACTIVITY Фаза 5 (TD-237, пункт 14): индикатор стадии квеста.
 *
 * ## Почему три состояния, а не полоса прогресса
 *
 * Полоса прогресса возвращает визуальную новеллу: игрок начинает следить
 * за шкалой вместо чтения. Здесь важно другое — **заметить, что срок
 * подходит к концу**. Поэтому `FRESH` не рисуется вовсе: молчание —
 * это норма, и любой показ значит что-то.
 */
@Composable
fun QuestStageBanner(stage: QuestStage?, modifier: Modifier = Modifier) {
    // FRESH и null — норма, ничего не показываем.
    if (stage == null || stage == QuestStage.FRESH) return

    val (label, color) = when (stage) {
        QuestStage.STALE -> "СРОК ИСТЕКАЕТ" to Color(0xFFFFB74D)
        QuestStage.CLOSED -> "КВЕСТ ЗАКРЫТ" to Color(0xFFFF6E6E)
        QuestStage.FRESH -> return
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * ACTIVITY Фаза 5 (TD-237, пункт 14): цель текущего шага.
 *
 * `ObjectiveSpec` — только отображение: логика живёт в `condition`.
 * Если автор задал `text`, показываем его; иначе собираем из типа и цели,
 * чтобы контент без текста не оставался без подписи.
 */
@Composable
fun StepObjectiveLine(objective: ObjectiveSpec?, modifier: Modifier = Modifier) {
    if (objective == null || objective.type == ObjectiveType.NONE) return

    val text = objective.text?.takeIf { it.isNotBlank() } ?: describeObjective(objective)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Цель: ",
            color = Color(0xFF7A8CA0),
            fontSize = 13.sp,
        )
        Text(
            text = text,
            color = Color(0xFFB0C4DE),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * Подпись цели без авторского текста.
 *
 * Намеренно короткая: это fallback, а не полноценное описание. Автор,
 * которому нужна формулировка, пишет `objective.text`.
 */
internal fun describeObjective(objective: ObjectiveSpec): String {
    val target = objective.target?.takeIf { it.isNotBlank() }

    return when (objective.type) {
        ObjectiveType.NONE -> ""
        ObjectiveType.TALK_TO -> target?.let { "поговорить с $it" } ?: "поговорить"
        ObjectiveType.KILL ->
            if (target != null) "уничтожить $target (${objective.count})"
            else "уничтожить ${objective.count}"
        ObjectiveType.DELIVER ->
            if (target != null) "доставить $target (${objective.count})"
            else "доставить предмет"
        ObjectiveType.VISIT -> target?.let { "посетить $it" } ?: "посетить локацию"
        ObjectiveType.SCAN -> target?.let { "просканировать $it" } ?: "просканировать"
        ObjectiveType.SURVIVE -> "продержаться ${objective.count}"
    }
}
