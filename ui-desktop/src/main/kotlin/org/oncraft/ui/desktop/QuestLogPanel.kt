package org.oncraft.ui.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.Voice

/**
 * Read-only лог квеста.
 *
 * Строки сгруппированы по дням. Внутри дня — порядок задан QuestLogBuilder
 * (author → customer → compiler).
 *
 * Плоский список LogRow вместо вложенных циклов: Column
 * не поддерживает `entries.forEach { var lastDay ... }` — состояние
 * сбрасывается при рекомпозиции.
 *
 * Цвета — из ActivityDetailScreen (единый стиль для всех голосов).
 */
@Composable
fun QuestLogPanel(
    entries: List<LogEntry>,
    modifier: Modifier = Modifier
) {
    val rows = remember(entries) { buildLogRows(entries) }
    val scrollState = rememberScrollState()

    // Автоскролл вниз при добавлении новой строки
    LaunchedEffect(rows.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(
        modifier = modifier.verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        rows.forEach { row ->
            when (row) {
                is LogRow.Header -> DayHeader(row.day)
                is LogRow.Line -> LogLine(row.entry)
            }
        }
    }
}

// ── internal ──

/**
 * Плоское представление лога: заголовок дня + строки.
 *
 * @param key стабильный ключ для remember — (header по дню),
 *            (line по day+voice+hash текста). Hash допустим:
 *            одинаковые тексты в один день у одного голоса редки,
 *            а при повторе перерисуется один и тот же текст — визуально ок.
 */
private sealed interface LogRow {
    val key: String

    data class Header(val day: Int) : LogRow {
        override val key: String get() = "h_$day"
    }

    data class Line(val entry: LogEntry) : LogRow {
        override val key: String
            get() = "l_${entry.day}_${entry.voice.name}_${entry.text.hashCode()}"
    }
}

private fun buildLogRows(entries: List<LogEntry>): List<LogRow> {
    if (entries.isEmpty()) return emptyList()
    val rows = ArrayList<LogRow>(entries.size + 4)
    var lastDay = -1
    for (e in entries) {
        if (e.day != lastDay) {
            rows += LogRow.Header(e.day)
            lastDay = e.day
        }
        rows += LogRow.Line(e)
    }
    return rows
}

@Composable
private fun DayHeader(day: Int) {
    Text(
        text = "── день $day ──",
        color = Color(0xFFFFD54F),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    )
}

@Composable
private fun LogLine(entry: LogEntry) {
    val color = when (entry.voice) {
        Voice.SYSTEM -> Color(0xFF81C784)
        Voice.AUTHOR -> Color(0xFF78909C)
        Voice.CUSTOMER -> Color(0xFF80CBC4)
        Voice.COMPILER -> Color(0xFF7E57C2)
    }
    val prefix = when (entry.voice) {
        Voice.SYSTEM -> "[system]"
        Voice.AUTHOR -> "[author]"
        Voice.CUSTOMER -> "[customer]"
        Voice.COMPILER -> "[compiler]"
    }
    val fontStyle = if (entry.voice == Voice.SYSTEM) FontStyle.Normal else FontStyle.Italic
    Text(
        text = "$prefix ${entry.text}",
        color = color,
        fontSize = 13.sp,
        fontStyle = fontStyle,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
    )
}
