package org.oncraft.ui.desktop.storage

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.app.ship.LoadoutRules
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState
import org.oncraft.ui.desktop.LocationStorageScreen
import org.oncraft.ui.desktop.nav.Screen

/**
 * Экран склада локации, вынесенный из `Main.kt`.
 *
 * Решение 2026-10-21: у каждой локации свой **бесконечный** инвентарь.
 * Экран показывает трюм корабля и склад локации рядом, перенос — в обе стороны
 * через [LoadoutRules]. Ограничение есть только у корабля: предел массы корпуса,
 * и `transferToShip` сам откажет, если места нет.
 */
@Composable
internal fun StorageHost(
    root: RootSlices,
    scope: CoroutineScope,
    player: PlayerState.Active?,
    locationId: String,
    locationName: String,
    returnTo: Screen,
    navigateTo: (Screen) -> Unit,
) {
    val curShip = player?.activeShip
    if (player == null || curShip == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            Text("Ship not found", color = Color.Red)
        }
        return
    }

    LocationStorageScreen(
        locationName = locationName,
        ship = curShip,
        shipInventory = player.inventory,
        locationInventory = player.inventoryAt(locationId),
        onTakeToShip = { instanceId ->
            scope.launch {
                val cur = (root.session.playerEngine.current() as? Result.Success)
                    ?.value as? PlayerState.Active ?: return@launch
                val shipNow = cur.activeShip ?: return@launch
                val moved = LoadoutRules.transferToShip(
                    ship = shipNow,
                    shipInventory = cur.inventory,
                    locationInventory = cur.inventoryAt(locationId),
                    instanceId = instanceId,
                    nowMs = System.currentTimeMillis(),
                ) ?: return@launch
                root.session.playerEngine.restore(
                    cur.copy(inventory = moved.first, version = cur.version + 1)
                        .withLocationInventory(locationId, moved.second),
                    root.session.currentTick(),
                )
            }
        },
        onMoveToLocation = { instanceId ->
            scope.launch {
                val cur = (root.session.playerEngine.current() as? Result.Success)
                    ?.value as? PlayerState.Active ?: return@launch
                val moved = LoadoutRules.transferToLocation(
                    shipInventory = cur.inventory,
                    locationInventory = cur.inventoryAt(locationId),
                    instanceId = instanceId,
                    nowMs = System.currentTimeMillis(),
                ) ?: return@launch
                root.session.playerEngine.restore(
                    cur.copy(inventory = moved.first, version = cur.version + 1)
                        .withLocationInventory(locationId, moved.second),
                    root.session.currentTick(),
                )
            }
        },
        onBack = { navigateTo(returnTo) },
    )
}
