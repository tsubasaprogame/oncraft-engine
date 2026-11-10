package org.oncraft.ui.desktop.systemmap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance

/**
 * TD-74 Шов 2: боевой оверлей экрана системы. Вынесено из SystemMapView.
 *
 * Показывает в правом нижнем углу:
 *   — фазу единого цикла (Turn: Planning / Turn: In progress);
 *   — панель цели, если она выбрана: имя, hull/shield reduction, дистанция, последний урон.
 *
 * Панель цели показывается и в бою, и вне боя (TD-20.1) — она полезна
 * и для мирного преследования.
 *
 * @param combatTarget id корабля-цели или null
 * @param combatLastDamage последний полученный целью урон (0 — не показывать)
 */
@Composable
internal fun CombatOverlay(
    session: FlightSession,
    combatTarget: String?,
    combatLastDamage: Int = 0,
    landingProgress: Float = 0f,
    landingActive: Boolean = false,
    worldPhase: WorldPhase = WorldPhase.PLANNING,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) {
            // TD-63 шаг 5: единый цикл — мир и бой используют одну фазу.
            val (phaseLabel, phaseColor) = when (worldPhase) {
                WorldPhase.PLANNING ->
                    "Turn: Planning" to Color(0xFFFFC107)
                WorldPhase.RESOLVING ->
                    "Turn: In progress" to Color(0xFFF44336)
            }
            Box(
                modifier = Modifier
                    .background(phaseColor, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(phaseLabel, color = Color.White, fontWeight = FontWeight.Bold)
            }

            // TD-20.1: цель — показывается и в бою, и вне боя, если цель выбрана.
            if (combatTarget != null) {
                val targetShip = session.state.findShip(combatTarget)
                if (targetShip != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Target: ${targetShip.ship.name}",
                        color = Color.White,
                        fontSize = 11.sp
                    )
                    val playerShip = session.playerShip()
                    val dist = if (playerShip != null) {
                        val dx = (targetShip.positionFloat.first - playerShip.positionFloat.first).toDouble()
                        val dy = (targetShip.positionFloat.second - playerShip.positionFloat.second).toDouble()
                        kotlin.math.sqrt(dx * dx + dy * dy).toInt()
                    } else 0
                    Text(
                        text = buildCombatTargetStatus(targetShip.ship),
                        color = Color(0xFFFFCC80),
                        fontSize = 11.sp
                    )
                    Text(
                        text = "Dist: $dist",
                        color = if (dist <= 200) Color(0xFF81C784) else Color(0xFFE57373),
                        fontSize = 11.sp
                    )
                    if (combatLastDamage > 0) {
                        Text(
                            text = "Last hit: -$combatLastDamage",
                            color = Color(0xFFFF8A80),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

internal fun buildCombatTargetStatus(ship: ShipInstance): String =
    "Hull ${ship.hullHp}/${ship.maxHullHp}  Shield ${ship.stats["shieldReduction"] ?: 0}%"
