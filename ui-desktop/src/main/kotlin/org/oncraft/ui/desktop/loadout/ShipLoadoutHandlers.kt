package org.oncraft.ui.desktop.loadout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.app.ship.DockingContext
import org.oncraft.app.ship.DockingKind
import org.oncraft.app.ship.LoadoutRules
import org.oncraft.app.ship.ShipLoadoutService
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.world.AppShellState

/**
 * Обработчики экрана корабля, вынесенные из `Main.kt`.
 *
 * Раньше пять callback'ов (`install` / `uninstall` / `swap` / `move` / `unlock`)
 * плюс снятие корпуса и синхронизация слотов жили вложенными блоками внутри
 * `OnCraftApp` и повторяли один и тот же каркас: прочитать `PlayerState.Active`,
 * вызвать сервис, пересчитать статы, записать `restore`.
 *
 * Здесь этот каркас собран в одном месте ([applyLoadoutEdit]) — новый обработчик
 * пишется одной строкой, а не копипастой на 35 строк.
 *
 * Слой остаётся UI: функции только связывают Compose с доменом, бизнес-логика
 * живёт в [ShipLoadoutService] и [LoadoutRules].
 */
internal object ShipLoadoutHandlers {

    /** Шаблон, от которого считается база статов при пересчёте лоадаута. */
    private const val STARTER_SHIP_TEMPLATE = "starter_ship"

    /**
     * Где игрок находится — от этого зависит, можно ли менять корпус.
     *
     * Берётся из экрана возврата: `Facility` — станция, `Planet` — планета/луна,
     * всё остальное — открытый космос.
     */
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

    /**
     * Общий каркас любой правки лоадаута.
     *
     * @param edit чистая операция домена; `null` — правка невалидна, ничего не меняем
     */
    private fun applyLoadoutEdit(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        edit: (player: PlayerState.Active, ship: org.oncraft.ship.model.ShipInstance) ->
            ShipLoadoutService.ShipEditResult?,
    ) {
        scope.launch {
            val ps = (root.session.playerEngine.current() as? Result.Success)
                ?.value as? PlayerState.Active ?: return@launch
            val curShip = ps.activeShip ?: return@launch

            val result = edit(ps, curShip) ?: return@launch

            val newShip = ShipLoadoutService.recomputeShip(
                ship = result.ship,
                slots = result.ship.slots,
                modules = root.registry.module,
                hulls = root.registry.hull,
                templateId = STARTER_SHIP_TEMPLATE,
                templates = { id -> root.registry.template.get(id) },
                overloadMode = appState.appSettings.overloadMode,
            )
            root.session.playerEngine.restore(
                ps.copy(
                    ships = ps.ships.filter { it.id != curShip.id } + newShip,
                    activeShipId = curShip.id,
                    inventory = result.inventory,
                    version = ps.version + 1,
                )
            )
        }
    }

    internal fun install(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        instanceId: String,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        ShipLoadoutService.install(
            ship = ship,
            inventory = ps.inventory,
            slotIndex = slotIndex,
            instanceId = instanceId,
            modules = root.registry.module,
            dock = dock,
            nowMs = System.currentTimeMillis(),
        )
    }

    internal fun uninstall(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        ShipLoadoutService.uninstall(
            ship = ship,
            inventory = ps.inventory,
            slotIndex = slotIndex,
            nowMs = System.currentTimeMillis(),
            dock = dock,
        )
    }

    internal fun swap(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        newInstanceId: String,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        ShipLoadoutService.swap(
            ship = ship,
            inventory = ps.inventory,
            slotIndex = slotIndex,
            newInstanceId = newInstanceId,
            nowMs = System.currentTimeMillis(),
            modules = root.registry.module,
            dock = dock,
        )
    }

    internal fun moveModule(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        fromIndex: Int,
        toIndex: Int,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        val moved = ShipLoadoutService.moveModule(
            ship = ship,
            fromIndex = fromIndex,
            toIndex = toIndex,
            dock = dock,
        ) ?: return@applyLoadoutEdit null
        ShipLoadoutService.ShipEditResult(moved, ps.inventory)
    }

    internal fun removeHull(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        ShipLoadoutService.removeHull(
            ship = ship,
            inventory = ps.inventory,
            dock = dock,
            nowMs = System.currentTimeMillis(),
        )
    }

    /**
     * Надеть корпус из инвентаря.
     *
     * **Почему этого метода не было.** `removeHull` в UI существовал, а обратной
     * операции — нет: корпус снимался, но надеть новый было физически нечем.
     * Игрок оставался без корабля и без выхода из этого состояния.
     *
     * @param instanceId инстанс корпуса в инвентаре
     */
    internal fun installHull(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        instanceId: String,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        val templateId = ps.inventory.find(instanceId)?.templateId ?: return@applyLoadoutEdit null
        val hull = root.registry.hull.get(templateId) ?: return@applyLoadoutEdit null
        ShipLoadoutService.installHull(
            ship = ship,
            inventory = ps.inventory,
            hull = hull,
            dock = dock,
            nowMs = System.currentTimeMillis(),
            modules = root.registry.module,
        )
    }

    /**
     * Разблокировка слота — единственная операция с кредитами, поэтому каркас свой.
     *
     * @param onPaidNotEnough вызывается, когда кредитов не хватило (UI показывает ошибку)
     */
    internal fun unlockSlot(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        onPaidNotEnough: (cost: Long) -> Unit,
    ) {
        scope.launch {
            val ps = (root.session.playerEngine.current() as? Result.Success)
                ?.value as? PlayerState.Active ?: return@launch
            val curShip = ps.activeShip ?: return@launch
            val cost = curShip.slots.firstOrNull { it.index == slotIndex }?.unlockCost
                ?: return@launch

            val spend = root.session.playerEngine.spendCredits(cost)
            if (spend !is Result.Success) {
                onPaidNotEnough(cost)
                return@launch
            }
            val paid = (spend.value as? PlayerState.Active) ?: return@launch
            val unlocked = ShipLoadoutService.unlockSlot(
                ship = curShip,
                slotIndex = slotIndex,
                dock = dock,
            ) ?: return@launch

            val newShip = ShipLoadoutService.recomputeShip(
                ship = unlocked,
                slots = unlocked.slots,
                modules = root.registry.module,
                hulls = root.registry.hull,
                templateId = STARTER_SHIP_TEMPLATE,
                templates = { id -> root.registry.template.get(id) },
                overloadMode = appState.appSettings.overloadMode,
            )
            root.session.playerEngine.restore(
                paid.copy(
                    ships = paid.ships.filter { it.id != curShip.id } + newShip,
                    activeShipId = curShip.id,
                    version = paid.version + 1,
                )
            )
            appState.unlockError = null
        }
    }

    /**
     * Синхронизировать слоты сохранённого корабля с актуальной сеткой корпуса.
     *
     * Нужно из-за контентных миграций (например, hull_mk1 перешёл с 7 слотов
     * на 11). Без этого модуль нельзя поставить в слот, которого в старом
     * наборе не было.
     */
    @Composable
    internal fun SyncSlotsOnEnter(
        root: RootSlices,
        appState: AppShellState,
        shipId: String,
        hullId: String?,
    ) {
        LaunchedEffect(shipId, hullId) {
            val cur = (root.session.playerEngine.current() as? Result.Success)
                ?.value as? PlayerState.Active ?: return@LaunchedEffect
            val curShip = cur.activeShip ?: return@LaunchedEffect
            val hullBp = curShip.hullId?.let { root.registry.hull.get(it) }
                ?: return@LaunchedEffect

            val expected = hullBp.providesSlots.map { it.type to it.index }
            val actual = curShip.slots.map { it.type to it.index }
            if (expected == actual) return@LaunchedEffect

            val (fixedShip, fixedInv) = ShipLoadoutService.syncSlotsToHull(
                ship = curShip,
                hull = hullBp,
                inventory = cur.inventory,
                nowMs = System.currentTimeMillis(),
            )
            val recomputed = ShipLoadoutService.recomputeShip(
                ship = fixedShip,
                slots = fixedShip.slots,
                modules = root.registry.module,
                hulls = root.registry.hull,
                templateId = STARTER_SHIP_TEMPLATE,
                templates = { id -> root.registry.template.get(id) },
                overloadMode = appState.appSettings.overloadMode,
            )
            root.session.playerEngine.restore(
                cur.copy(
                    ships = cur.ships.filter { it.id != curShip.id } + recomputed,
                    activeShipId = curShip.id,
                    inventory = fixedInv,
                    version = cur.version + 1,
                )
            )
        }
    }

    /**
     * Сменить выделение энергии у модуля в слоте.
     *
     * Домен уже проверил допустимость значения (`Slot.withAllocation` клампит
     * в 0..200); бюджет контролируется в UI через `LoadoutRules.canRaiseAllocation`,
     * чтобы кнопка была видимо недоступна, а не молча отказывала.
     */
    internal fun setAllocation(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        allocation: Int,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        if (ship.slots.none { it.index == slotIndex }) return@applyLoadoutEdit null
        ShipLoadoutService.ShipEditResult(
            ship = ship.copy(
                slots = ship.slots.map {
                    if (it.index == slotIndex) it.withAllocation(allocation) else it
                },
            ),
            // Энергия не трогает инвентарь — возвращаем текущий, чтобы не затереть.
            inventory = ps.inventory,
        )
    }

    /** Включить или выключить модуль в слоте. */
    internal fun setEnabled(
        root: RootSlices,
        appState: AppShellState,
        scope: CoroutineScope,
        dock: DockingContext,
        slotIndex: Int,
        enabled: Boolean,
    ) = applyLoadoutEdit(root, appState, scope) { ps, ship ->
        if (ship.slots.none { it.index == slotIndex }) return@applyLoadoutEdit null
        ShipLoadoutService.ShipEditResult(
            ship = ship.copy(
                slots = ship.slots.map {
                    if (it.index == slotIndex) it.withEnabled(enabled) else it
                },
            ),
            inventory = ps.inventory,
        )
    }
}
