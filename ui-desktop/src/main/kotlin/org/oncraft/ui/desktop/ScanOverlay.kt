package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.session.api.FlightSession

/**
 * TD-22a-ui: оверлей сканирования чужого корабля.
 *
 * Состояния:
 *  - canScan = true  -> ShipScreen (readOnly) + cargo-панель сбоку.
 *  - canScan = false -> "Signal jammed" + значения scanner vs shield.
 *
 * Закрытие: кнопка X или Esc.
 */
@Composable
fun ScanOverlay(
    session: FlightSession,
    targetId: String,
    modules: Map<String, ModuleBlueprint>,
    cargo: Map<String, Int>,
    onClose: () -> Unit,
) {
    val target = session.state.findShip(targetId)
    if (target == null) {
        onClose()
        return
    }

    val playerId = session.playerShipId
    val player = session.state.findShip(playerId)
    val canScan = session.canScan(playerId, targetId)

    val playerScanner = player?.ship?.scannerPercent ?: 0
    val targetShield = target.ship.stats["damageReduction"] ?: 0
    val targetName = target.ship.name
    val targetFaction = target.faction ?: "unknown"

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.82f))
            .focusRequester(focusRequester)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onClose()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.92f)
                .background(Color(0xFF0F172A))
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "SCAN: $targetName",
                        color = Color(0xFF42A5F5),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Faction: $targetFaction",
                        color = Color(0xFFB0BEC5),
                        fontSize = 13.sp,
                    )
                }
                Text(
                    "\u2715",
                    fontSize = 24.sp,
                    color = Color(0xFFB0BEC5),
                    modifier = Modifier
                        .clickable(onClick = onClose)
                        .padding(8.dp),
                )
            }

            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0xFF1E293B)),
            )
            Spacer(Modifier.height(12.dp))

            if (canScan) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Box(modifier = Modifier.weight(0.7f).fillMaxHeight()) {
                        ShipScreen(
                            ship = target.ship,
                            modules = modules,
                            inventory = null,
                            readOnly = true,
                            onBack = onClose,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(
                        modifier = Modifier
                            .weight(0.3f)
                            .fillMaxHeight()
                            .padding(start = 8.dp),
                    ) {
                        Text(
                            "Cargo (${cargo.values.sum()})",
                            color = Color(0xFF90A4AE),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(8.dp))
                        if (cargo.isEmpty()) {
                            Text(
                                "(empty)",
                                color = Color(0xFF78909C),
                                fontSize = 13.sp,
                            )
                        } else {
                            cargo.forEach { (templateId, count) ->
                                val name = modules[templateId]?.name ?: templateId
                                Text(
                                    "\u25C6 $name \u00D7$count",
                                    color = Color(0xFFE0E0E0),
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "\u26A0 SIGNAL JAMMED",
                            color = Color(0xFFFF5252),
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Shield interference blocks scan",
                            color = Color(0xFFB0BEC5),
                            fontSize = 15.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Scanner $playerScanner  vs  Shield $targetShield",
                            color = Color(0xFF78909C),
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(28.dp))
                        Text("Hull:   ???", color = Color(0xFF78909C), fontSize = 14.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("Shield: ???", color = Color(0xFF78909C), fontSize = 14.sp)
                    }
                }
            }
        }
    }
}
