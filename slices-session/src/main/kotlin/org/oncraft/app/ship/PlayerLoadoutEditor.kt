package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.inventory.model.Inventory
import org.oncraft.player.engine.ActiveUpdate
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate

data class LoadoutConfig(
    val overloadMode: String = "hull",
    val baseTemplateId: String = "starter_ship",
)

sealed interface ShipEdit {
    data class InstallModule(val slotIndex: Int, val instanceId: String) : ShipEdit
    data class UninstallModule(val slotIndex: Int) : ShipEdit
    data class SwapModule(val slotIndex: Int, val newInstanceId: String) : ShipEdit
    data class MoveModule(val fromIndex: Int, val toIndex: Int) : ShipEdit
    data class UnlockSlot(val slotIndex: Int) : ShipEdit
    data class InstallHull(val instanceId: String) : ShipEdit
    data object RemoveHull : ShipEdit
    data class SetEnergyAllocation(val slotIndex: Int, val allocation: Int) : ShipEdit
    data class SetModuleEnabled(val slotIndex: Int, val enabled: Boolean) : ShipEdit
    data object SyncSlotsWithHull : ShipEdit
}

sealed interface LoadoutEditRejection {
    data object NoActivePlayer : LoadoutEditRejection
    data object NoActiveShip : LoadoutEditRejection
    data class InvalidEdit(val message: String) : LoadoutEditRejection
    data class InsufficientCredits(val cost: Long, val available: Long) : LoadoutEditRejection
}

sealed interface LoadoutEditOutcome {
    data class Committed(val player: PlayerState.Active) : LoadoutEditOutcome
    data class Unchanged(val player: PlayerState.Active) : LoadoutEditOutcome
    data class Rejected(val reason: LoadoutEditRejection) : LoadoutEditOutcome
    data class Failed(val error: OnCraftError) : LoadoutEditOutcome
}

class PlayerLoadoutEditor internal constructor(
    private val playerEngine: PlayerEngine,
    private val modules: ModuleRegistry,
    private val hulls: HullRegistry,
    private val shipTemplates: (String) -> ShipTemplate?,
    private val config: () -> LoadoutConfig,
    private val nowMs: () -> Long,
    private val recalculator: LoadoutRecalculator,
) {
    constructor(
        playerEngine: PlayerEngine,
        modules: ModuleRegistry,
        hulls: HullRegistry,
        shipTemplates: (String) -> ShipTemplate?,
        config: () -> LoadoutConfig = { LoadoutConfig() },
        nowMs: () -> Long = System::currentTimeMillis,
    ) : this(
        playerEngine,
        modules,
        hulls,
        shipTemplates,
        config,
        nowMs,
        ProductionLoadoutRecalculator(),
    )

    suspend fun edit(
        command: ShipEdit,
        dock: DockingContext = DockingContext.InFlight,
    ): LoadoutEditOutcome {
        val result = playerEngine.updateActiveOutcome { player ->
            val activeShip = player.activeShip
                ?: return@updateActiveOutcome ActiveUpdate.Keep(
                    LoadoutEditOutcome.Rejected(LoadoutEditRejection.NoActiveShip)
                )

            when (val built = buildDraft(command, dock, player, activeShip)) {
                is DraftResult.Rejected -> ActiveUpdate.Keep(LoadoutEditOutcome.Rejected(built.reason))
                is DraftResult.Changed -> {
                    val draft = built.draft
                    if (draft.ship == activeShip &&
                        draft.inventory == player.inventory &&
                        draft.credits == player.credits
                    ) {
                        ActiveUpdate.Keep(LoadoutEditOutcome.Unchanged(player))
                    } else {
                        try {
                            val (newShip, newInventory) = recalculate(draft)
                            val updated = player.withEditedShip(activeShip, newShip, newInventory, draft.credits)
                            ActiveUpdate.Commit(updated, LoadoutEditOutcome.Committed(updated))
                        } catch (error: Exception) {
                            ActiveUpdate.Keep(
                                LoadoutEditOutcome.Failed(
                                    OnCraftError.EngineError("Loadout recalculation failed", error)
                                )
                            )
                        }
                    }
                }
            }
        }

        return when (result) {
            is Result.Success -> result.value
            is Result.Failure -> when (val error = result.error) {
                is OnCraftError.PlayerNotFound ->
                    LoadoutEditOutcome.Rejected(LoadoutEditRejection.NoActivePlayer)
                is OnCraftError -> LoadoutEditOutcome.Failed(error)
                else -> LoadoutEditOutcome.Failed(
                    OnCraftError.EngineError("Player update failed", error)
                )
            }
        }
    }

    private fun buildDraft(
        command: ShipEdit,
        dock: DockingContext,
        player: PlayerState.Active,
        activeShip: ShipInstance,
    ): DraftResult = when (command) {
        is ShipEdit.InstallModule -> ShipLoadoutService.install(
            ship = activeShip,
            inventory = player.inventory,
            slotIndex = command.slotIndex,
            instanceId = command.instanceId,
            modules = modules,
            dock = dock,
            nowMs = nowMs(),
        ).toDraft(player)

        is ShipEdit.UninstallModule -> ShipLoadoutService.uninstall(
            activeShip, player.inventory, command.slotIndex, nowMs(), dock,
        ).toDraft(player)

        is ShipEdit.SwapModule -> ShipLoadoutService.swap(
            activeShip, player.inventory, command.slotIndex, command.newInstanceId,
            nowMs(), modules, dock,
        ).toDraft(player)

        is ShipEdit.MoveModule -> ShipLoadoutService.moveModule(
            activeShip, command.fromIndex, command.toIndex, dock,
        )?.let { moved ->
            DraftResult.Changed(LoadoutDraft(moved, player.inventory, player.credits))
        } ?: DraftResult.Rejected(LoadoutEditRejection.InvalidEdit("Invalid module move"))

        is ShipEdit.SetModuleEnabled -> {
            val slot = activeShip.slots.firstOrNull { it.index == command.slotIndex }
                ?: return DraftResult.Rejected(
                    LoadoutEditRejection.InvalidEdit("Unknown slot: ${command.slotIndex}")
                )
            DraftResult.Changed(
                LoadoutDraft(
                    ship = activeShip.copy(
                        slots = activeShip.slots.map {
                            if (it.index == slot.index) it.withEnabled(command.enabled) else it
                        },
                    ),
                    inventory = player.inventory,
                    credits = player.credits,
                ),
            )
        }

        is ShipEdit.SetEnergyAllocation -> {
            val slot = activeShip.slots.firstOrNull { it.index == command.slotIndex }
                ?: return DraftResult.Rejected(
                    LoadoutEditRejection.InvalidEdit("Unknown slot: ${command.slotIndex}")
                )
            DraftResult.Changed(
                LoadoutDraft(
                    ship = activeShip.copy(
                        slots = activeShip.slots.map {
                            if (it.index == slot.index) it.withAllocation(command.allocation) else it
                        },
                    ),
                    inventory = player.inventory,
                    credits = player.credits,
                ),
            )
        }

        else -> DraftResult.Rejected(
            LoadoutEditRejection.InvalidEdit("Unsupported command: ${command::class.simpleName}")
        )
    }

    private fun ShipLoadoutService.ShipEditResult?.toDraft(
        player: PlayerState.Active,
    ): DraftResult = this?.let { result ->
        DraftResult.Changed(
            LoadoutDraft(
                ship = result.ship,
                inventory = result.inventory,
                credits = player.credits,
            )
        )
    } ?: DraftResult.Rejected(LoadoutEditRejection.InvalidEdit("Invalid module install"))

    private fun recalculate(draft: LoadoutDraft): Pair<ShipInstance, Inventory> {
        val settings = config()
        val baseTemplate = shipTemplates(settings.baseTemplateId)
        val hull = draft.ship.hullId?.let(hulls::get)
        val resolveTemplate = { instanceId: String -> draft.inventory.find(instanceId)?.templateId }

        return when (draft.reconciliation) {
            Reconciliation.STANDARD -> recalculator.recompute(
                draft.ship,
                draft.ship.slots,
                modules,
                baseTemplate,
                hull,
                settings.overloadMode,
                resolveTemplate,
            ) to draft.inventory

            Reconciliation.HULL_INSTALL,
            Reconciliation.HULL_SYNC,
            -> error("Unsupported reconciliation: ${draft.reconciliation}")
        }
    }

    private fun PlayerState.Active.withEditedShip(
        previous: ShipInstance,
        replacement: ShipInstance,
        newInventory: Inventory,
        newCredits: Long,
    ): PlayerState.Active = copy(
        ships = ships.map { ship -> if (ship.id == previous.id) replacement else ship },
        ship = ship?.let { legacy -> if (legacy.id == previous.id) replacement else legacy },
        activeShipId = activeShipId,
        inventory = newInventory,
        credits = newCredits,
        version = version + 1,
    )
}

private enum class Reconciliation { STANDARD, HULL_INSTALL, HULL_SYNC }

private data class LoadoutDraft(
    val ship: ShipInstance,
    val inventory: Inventory,
    val credits: Long,
    val reconciliation: Reconciliation = Reconciliation.STANDARD,
)

private sealed interface DraftResult {
    data class Changed(val draft: LoadoutDraft) : DraftResult
    data class Rejected(val reason: LoadoutEditRejection) : DraftResult
}
