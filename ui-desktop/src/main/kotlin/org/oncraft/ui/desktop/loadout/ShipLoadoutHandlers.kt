package org.oncraft.ui.desktop.loadout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.app.ship.DockingContext
import org.oncraft.app.ship.DockingKind
import org.oncraft.app.ship.LoadoutConfig
import org.oncraft.app.ship.LoadoutEditOutcome
import org.oncraft.app.ship.LoadoutEditRejection
import org.oncraft.app.ship.PlayerLoadoutEditor
import org.oncraft.app.ship.ShipEdit
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.world.AppShellState

/** Обработчики экрана корабля: Compose только отправляет команды редактору лоадаута. */
internal object ShipLoadoutHandlers {

    /**
     * Где игрок находится — от этого зависит, можно ли менять корпус.
     *
     * @param isMoon предикат «этот id — луна». Передаётся снаружи, потому что
     *   реестр галактики живёт в `RootSlices`, а этот метод чистый.
     *   Раньше луна определялась по `id.startsWith("moon")`, но в контенте ни
     *   одна луна так не называется — `luna`, `phobos`, `io`, `tc2_moon_a` — и все
     *   они числились планетами.
     */
    internal fun dockingFor(
        returnTo: Screen?,
        isMoon: (String) -> Boolean = { false },
    ): DockingContext = when (returnTo) {
        is Screen.Facility -> DockingContext.Docked(
            locationId = returnTo.facilityId,
            kind = DockingKind.STATION,
        )
        is Screen.Planet -> DockingContext.Docked(
            locationId = returnTo.planetId,
            kind = if (isMoon(returnTo.planetId)) DockingKind.MOON else DockingKind.PLANET,
        )
        // Всё, что открывается С локации, — это тоже локальная работа:
        // диалог с NPC, склад, список заданий. Раньше они попадали в InFlight,
        // и игрок внутри здания на планете не мог сменить корпус
        // (жалоба владельца: «менять только на экране земли»).
        is Screen.Dialogue -> DockingContext.Docked(
            locationId = returnTo.dialogueId,
            kind = DockingKind.STATION,
        )
        is Screen.Storage -> DockingContext.Docked(
            locationId = returnTo.locationId,
            kind = if (isMoon(returnTo.locationId)) DockingKind.MOON else DockingKind.PLANET,
        )
        is Screen.TasksList -> DockingContext.Docked(
            locationId = returnTo.facilityId ?: "tasks",
            kind = DockingKind.STATION,
        )
        // Ship и ActivityDetail несут свой returnTo: разворачиваем рекурсивно,
        // иначе вход в корабль из здания терял бы локальность.
        is Screen.Ship -> dockingFor(returnTo.returnTo, isMoon)
        is Screen.ActivityDetail -> dockingFor(returnTo.returnTo, isMoon)
        is Screen.Market -> dockingFor(returnTo.returnTo, isMoon)
        else -> DockingContext.InFlight
    }

    private fun editor(root: RootSlices, appState: AppShellState): PlayerLoadoutEditor =
        PlayerLoadoutEditor(
            playerEngine = root.session.playerEngine,
            modules = root.registry.module,
            hulls = root.registry.hull,
            shipTemplates = { id -> root.registry.template.get(id) as? org.oncraft.template.model.ShipTemplate },
            config = { LoadoutConfig(overloadMode = appState.appSettings.overloadMode) },
        )

    private fun submit(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        command: ShipEdit,
        onOutcome: (LoadoutEditOutcome) -> Unit = {},
    ) {
        scope.launch {
            onOutcome(editor(root, appState).edit(command, dock))
        }
    }

    internal fun install(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        instanceId: String,
    ) = submit(root, appState, scope, dock, ShipEdit.InstallModule(slotIndex, instanceId))

    internal fun uninstall(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
    ) = submit(root, appState, scope, dock, ShipEdit.UninstallModule(slotIndex))

    internal fun swap(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        newInstanceId: String,
    ) = submit(root, appState, scope, dock, ShipEdit.SwapModule(slotIndex, newInstanceId))

    internal fun moveModule(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        fromIndex: Int,
        toIndex: Int,
    ) = submit(root, appState, scope, dock, ShipEdit.MoveModule(fromIndex, toIndex))

    internal fun removeHull(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
    ) = submit(root, appState, scope, dock, ShipEdit.RemoveHull)

    internal fun installHull(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        instanceId: String,
    ) = submit(root, appState, scope, dock, ShipEdit.InstallHull(instanceId))

    internal fun handleUnlockOutcome(
        outcome: LoadoutEditOutcome,
        onPaidNotEnough: (cost: Long) -> Unit,
        clearError: () -> Unit,
    ) {
        when (outcome) {
            is LoadoutEditOutcome.Rejected -> {
                val reason = outcome.reason
                if (reason is LoadoutEditRejection.InsufficientCredits) {
                    onPaidNotEnough(reason.cost)
                } else {
                    clearError()
                }
            }
            is LoadoutEditOutcome.Committed,
            is LoadoutEditOutcome.Unchanged -> clearError()
            is LoadoutEditOutcome.Failed -> Unit
        }
    }

    internal fun unlockSlot(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        onPaidNotEnough: (cost: Long) -> Unit,
    ) = submit(root, appState, scope, dock, ShipEdit.UnlockSlot(slotIndex)) { outcome ->
        handleUnlockOutcome(outcome, onPaidNotEnough) { appState.unlockError = null }
    }

    @Composable
    internal fun SyncSlotsOnEnter(
        root: RootSlices,
        appState: AppShellState,
        shipId: String,
        hullId: String?,
    ) {
        LaunchedEffect(shipId, hullId) {
            editor(root, appState).edit(ShipEdit.SyncSlotsWithHull)
        }
    }

    internal fun setAllocation(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        allocation: Int,
    ) = submit(root, appState, scope, dock, ShipEdit.SetEnergyAllocation(slotIndex, allocation))

    internal fun setEnabled(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        enabled: Boolean,
    ) = submit(root, appState, scope, dock, ShipEdit.SetModuleEnabled(slotIndex, enabled))
}
