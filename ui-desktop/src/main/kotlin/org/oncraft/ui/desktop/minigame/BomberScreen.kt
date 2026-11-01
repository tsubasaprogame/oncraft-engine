package org.oncraft.ui.desktop.minigame

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.minigame.bomber.BomberConfig
import org.oncraft.minigame.bomber.BomberMove
import org.oncraft.minigame.bomber.BomberState
import org.oncraft.minigame.model.MinigameOutcome
import org.oncraft.ui.desktop.SoundButton

/**
 * ACTIVITY Фаза 5: экран «Бомбера».
 *
 * ## Что здесь есть и чего нет
 *
 * Только отрисовка готового состояния и отправка хода. Вся логика
 * (доступные ходы, применение, исход) — в [MinigameSession], которая
 * тестируется на числах без Compose.
 *
 * ## Почему исход отправляется сразу, а не накапливается
 *
 * Квест должен продолжиться ровно один раз. Экран запоминает, что исход
 * уже отправлен, и повторно не зовёт `onFinished` — иначе двойной клик
 * продвинул бы сюжет дважды.
 */
@Composable
fun BomberScreen(
    config: BomberConfig,
    activityId: String,
    stepId: String,
    onFinished: (outcome: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // ACTIVITY Фаза 6: парный вход/выход. Состояние игры живёт, пока экран
    // на этом шаге; смена шага пересоздаёт его, и партия не «переезжает»
    // на следующий шаг квеста.
    var state by remember(activityId, stepId) {
        mutableStateOf(MinigameSession.startBomber(config, activityId, stepId))
    }
    var sent by remember(activityId, stepId) { mutableStateOf(false) }

    val outcome: MinigameOutcome? = MinigameSession.outcomeFor(state, config)
    if (outcome != null && !sent) {
        sent = true
        onFinished(MinigameSession.outcomeToWire(outcome))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
            .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp))
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Text("БОМБЕР", color = Color(0xFFFFD54F), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Ветер ${state.windSpeed} · топливо ${state.fuel} · время ${state.tick}",
            color = Color(0xFF8FA3B8),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(8.dp))

        BomberGrid(state = state, config = config)
        Spacer(Modifier.height(10.dp))

        Text(
            "Снаряды: " + config.ammo.keys.joinToString("  ") {
                "$it ${state.ammoOf(it)}"
            },
            color = Color(0xFFB0C4DE),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(8.dp))

        if (outcome != null) {
            Text(
                when (outcome) {
                    MinigameOutcome.Win -> "ГОРОД ВЗЯТ"
                    else -> "ПРОВАЛ"
                },
                color = if (outcome == MinigameOutcome.Win) Color(0xFF66BB6A) else Color(0xFFFF6E6E),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            return@Column
        }

        // Ходы: перелёты, выстрелы, ожидание. Список приходит из игры,
        // экран не решает, что разрешено.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).forEach { (dx, dy) ->
                val move = BomberMove.Move(dx, dy)
                if (move in MinigameSession.movesFor(state, config)) {
                    SoundButton(
                        onClick = { state = MinigameSession.applyBomber(state, move, config) },
                        modifier = Modifier.width(44.dp),
                    ) { Text(arrow(dx, dy), color = Color.White) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            config.ammo.keys.forEach { type ->
                val move = BomberMove.Shoot(type)
                val available = move in MinigameSession.movesFor(state, config)
                SoundButton(
                    onClick = { state = MinigameSession.applyBomber(state, move, config) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        type.take(3).uppercase(),
                        color = if (available) Color.White else Color.Gray,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))

        SoundButton(
            onClick = {
                state = MinigameSession.applyBomber(state, BomberMove.Wait(), config)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Ждать · ветер меняется", color = Color(0xFFB0C4DE), fontSize = 11.sp) }
    }
}

/** Карта: цвет клетки = тип урона; закрашенная — уже поражена. */
@Composable
private fun BomberGrid(state: BomberState, config: BomberConfig) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (y in 0 until config.height) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (x in 0 until config.width) {
                    val destroyed = (x to y) in state.destroyed
                    val here = state.x == x && state.y == y
                    Box(
                        modifier = Modifier
                            .width(30.dp)
                            .height(30.dp)
                            .background(
                                when {
                                    destroyed -> Color(0xFF1B2430)
                                    here -> Color(0xFF3E5063)
                                    else -> colorFor(config.damageTypesAt(x, y))
                                },
                                RoundedCornerShape(3.dp),
                            )
                            .border(
                                if (here) 2.dp else 1.dp,
                                if (here) Color(0xFFFFD54F) else Color(0xFF2A3546),
                                RoundedCornerShape(3.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (here) Text("@", color = Color(0xFFFFD54F), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun colorFor(types: List<String>): Color = when (types.firstOrNull()) {
    "poison" -> Color(0xFF2E4D2A)
    "seismic" -> Color(0xFF4D3A2A)
    "thermal" -> Color(0xFF4D2A2A)
    else -> Color(0xFF1B2430)
}

private fun arrow(dx: Int, dy: Int): String = when {
    dx < 0 -> "<"
    dx > 0 -> ">"
    dy < 0 -> "^"
    else -> "v"
}
