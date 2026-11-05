package org.oncraft.app.ship

import org.oncraft.blueprint.model.HullBlueprint
import org.oncraft.blueprint.model.HullRegistry
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotDef
import org.oncraft.entity.model.SlotType
import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerSource
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import org.oncraft.template.model.ShipTemplate
import kotlin.test.assertIs

internal object InventoryFixtures {
    fun withItems(vararg items: ItemInstance): Inventory =
        items.fold(Inventory.EMPTY) { inventory, item -> inventory.add(item) }
}

internal object SlotFixtures {
    fun weapon(index: Int): Slot = Slot(type = SlotType.WEAPON, index = index)
    fun engine(index: Int): Slot = Slot(type = SlotType.ENGINE, index = index)
}

internal class CountingLoadoutRecalculator(
    private val delegate: LoadoutRecalculator = ProductionLoadoutRecalculator(),
) : LoadoutRecalculator {
    var calls: Int = 0
    var failure: RuntimeException? = null

    override fun recompute(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        instanceTemplateId: (String) -> String?,
    ): ShipInstance {
        calls += 1
        failure?.let { throw it }
        return delegate.recompute(ship, newSlots, modules, baseTemplate, hull, overloadMode, instanceTemplateId)
    }

    override fun recomputeWithOverflow(
        ship: ShipInstance,
        newSlots: List<Slot>,
        modules: ModuleRegistry,
        baseTemplate: ShipTemplate?,
        hull: HullBlueprint?,
        overloadMode: String,
        greedyRemap: Boolean,
        instanceTemplateId: (String) -> String?,
    ): Pair<ShipInstance, List<ModuleOverflow>> {
        calls += 1
        failure?.let { throw it }
        return delegate.recomputeWithOverflow(
            ship, newSlots, modules, baseTemplate, hull, overloadMode, greedyRemap, instanceTemplateId,
        )
    }
}

internal object LoadoutFixtures {
    fun ship(vararg slots: Slot): ShipInstance = ShipInstance(
        id = "ship-1",
        templateId = "starter_ship",
        name = "Ship",
        hullId = "hull_mk1",
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 50,
        maxShieldHp = 50,
        fuel = 20.0,
        maxFuel = 20.0,
        cargoCapacity = 100,
        speed = 5,
        slots = slots.toList(),
    )

    fun emptyGridShip(): ShipInstance = ship(
        SlotFixtures.weapon(0),
        SlotFixtures.weapon(1),
        SlotFixtures.engine(2),
        Slot(type = SlotType.HULL, index = 7, moduleId = "hull_mk1"),
    )

    fun shipWithModule(): ShipInstance = ship(
        SlotFixtures.weapon(0).withModule("laser_mk1"),
        SlotFixtures.weapon(1),
        SlotFixtures.engine(2),
        Slot(type = SlotType.HULL, index = 7, moduleId = "hull_mk1"),
    )

    fun otherShip(): ShipInstance = ship().copy(id = "ship-other", name = "Other")
}

internal class CountingPlayerSource(
    private val initial: PlayerState,
) : PlayerSource {
    override val id: String = "counting"
    var saves: Int = 0

    override suspend fun load(): Result<PlayerState> = Result.Success(initial)

    override suspend fun save(state: PlayerState): Result<Unit> {
        saves += 1
        return Result.Success(Unit)
    }
}

internal class LoadoutFixture(
    ship: ShipInstance = LoadoutFixtures.emptyGridShip(),
    inventory: Inventory = Inventory.EMPTY,
    credits: Long = 1000L,
    additionalHulls: List<HullBlueprint> = emptyList(),
) {
    val modules = ModuleRegistry().apply {
        register(
            ModuleBlueprint(
                "laser_mk1",
                "Laser",
                type = SlotType.WEAPON,
                hp = 20,
                weaponSpec = org.oncraft.blueprint.model.WeaponSpec(damage = 5, range = 100),
            )
        )
        register(ModuleBlueprint("engine_mk1", "Engine", type = SlotType.ENGINE))
        register(ModuleBlueprint("shield_mk1", "Shield", type = SlotType.SHIELD))
        register(ModuleBlueprint("reactor_mk1", "Reactor", type = SlotType.REACTOR))
    }

    private val defaultHull = HullBlueprint(
        id = "hull_mk1",
        name = "Light",
        baseHullHp = 100,
        baseShieldHp = 50,
        baseMass = 30,
        maxMass = 200,
        providesSlots = listOf(
            SlotDef(SlotType.WEAPON, 0, -1, 0),
            SlotDef(SlotType.WEAPON, 1, 1, 0),
            SlotDef(SlotType.ENGINE, 2, 0, 1),
            SlotDef(SlotType.HULL, 7, 0, 0),
        ),
    )

    val hulls = HullRegistry().apply {
        register(defaultHull)
        additionalHulls.forEach(::register)
    }

    private val initial = PlayerState.Active(
        playerId = "test_player",
        credits = credits,
        inventory = inventory,
        ships = listOf(ship, LoadoutFixtures.otherShip()),
        activeShipId = ship.id,
        version = 7L,
    )

    val source = CountingPlayerSource(initial)
    val engine = PlayerEngine("test_player", initial, playerSource = source)
    val recalculator = CountingLoadoutRecalculator()
    val editor = PlayerLoadoutEditor(
        playerEngine = engine,
        modules = modules,
        hulls = hulls,
        shipTemplates = { id ->
            ShipTemplate(
                id = id,
                name = "Starter",
                hullHp = 100,
                shieldHp = 50,
                maxFuel = 20,
                cargoCapacity = 100,
                speed = 5,
            ).takeIf { id == "starter_ship" }
        },
        config = { LoadoutConfig(overloadMode = "hull") },
        nowMs = { 10L },
        recalculator = recalculator,
    )

    suspend fun current(): PlayerState.Active =
        engine.current().getOrThrow() as PlayerState.Active

    fun assertCommitted(outcome: LoadoutEditOutcome): PlayerState.Active =
        assertIs<LoadoutEditOutcome.Committed>(outcome).player
}
