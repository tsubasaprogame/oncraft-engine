package org.oncraft.render.api

import com.fasterxml.jackson.annotation.JsonInclude

const val RENDER_SCHEMA_VERSION: Int = 1

enum class RenderMessageType { SNAPSHOT, COMMAND, COMMAND_ACK, PROTOCOL_ERROR, SNAPSHOT_DELTA }
enum class RenderWorldPhase { PLANNING, RESOLVING }
enum class RenderBodyKind { PLANET, MOON, STATION }
enum class RenderLocationKind { SPACE, PLANET, FACILITY }
enum class RenderCommandKind {
    START_TURN,
    SET_AUTOPILOT,
    HYPERJUMP,
    START_COMBAT,
    END_COMBAT,
    SET_WEAPON_TARGET,
    CLEAR_WEAPON_TARGET,
    REQUEST_LANDING,
    COMPLETE_LANDING,
    TAKEOFF,
    ENTER_FACILITY,
    LEAVE_FACILITY,
    START_HUB_DIALOGUE,
    CHOOSE_DIALOGUE,
    CLOSE_DIALOGUE,
    ACCEPT_ACTIVITY,
    CHOOSE_ACTIVITY,
    TURN_IN_ACTIVITY,
    BUY_MARKET_ITEM,
    SELL_MARKET_ITEM,
    REFUEL,
}

data class RenderPoint(val x: Float, val y: Float)

/**
 * Необязательный floating render origin в мировых единицах (`Double`, f64).
 * Поле аддитивное: старые снапшоты его не содержат, клиент берёт `(0,0,0)`.
 */
data class RenderOrigin(val x: Double, val y: Double, val z: Double)

data class RenderModuleState(
    val slotIndex: Int,
    val moduleId: String,
    val enabled: Boolean,
    val energyAllocation: Int,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val broken: Boolean = false,
)

data class RenderWeapon(
    val slotIndex: Int,
    val moduleId: String,
    val damage: Int,
    val range: Int,
    val initiative: Int,
    val damageType: String,
)

data class RenderWeaponTarget(
    val slotIndex: Int,
    val targetId: String,
)

data class RenderShot(
    val shooterId: String,
    val targetId: String,
    val from: RenderPoint,
    val to: RenderPoint,
    val damage: Int,
    val moduleId: String,
    val slotIndex: Int,
    val damageType: String,
    val volleyIndex: Int,
    val delayTicks: Int,
)

data class RenderCombat(
    val turnNumber: Int,
    val resolutionTicksTotal: Int,
    val tickRemaining: Int,
    val sharedTargetId: String?,
    val weaponTargets: List<RenderWeaponTarget> = emptyList(),
    val lastShots: List<RenderShot> = emptyList(),
)

data class RenderShip(
    val id: String,
    val player: Boolean,
    val position: RenderPoint,
    val heading: Double,
    val speed: Double,
    val hullHp: Int,
    val maxHullHp: Int,
    val shieldHp: Int,
    val maxShieldHp: Int,
    val modelId: String,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val modules: List<RenderModuleState> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val weapons: List<RenderWeapon> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val shieldReductionPercent: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val autopilotTarget: RenderPoint? = null,
)

data class RenderBody(
    val id: String,
    val kind: RenderBodyKind,
    val position: RenderPoint,
    val radius: Float,
    val modelId: String,
    /** Радиус круговой орбиты в единицах карты; null — орбиты нет. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitRadius: Float? = null,
    /**
     * Для луны — id планеты-родителя, вокруг которой считается орбита.
     * null у планеты: центром орбиты служит звезда системы.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitParentId: String? = null,
    /**
     * Центр круга орбиты в координатах карты. Для планеты — центр её
     * гелиоцентрической орбиты, для обычной луны — позиция планеты,
     * для барицентрической пары — общий центр масс (может лежать вне
     * планеты). null — клиент считает центр по [orbitParentId]/звезде.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitCenter: RenderPoint? = null,
)

/**
 * Звезда в центре системы. Рисуется клиентом как источник света и ореол;
 * на игровые правила не влияет.
 */
data class RenderStar(
    val starClass: String,
    val position: RenderPoint,
    val radius: Float,
)

data class RenderJumpPoint(
    val id: String,
    val targetSystemId: String,
    val position: RenderPoint,
    val radius: Float,
)

data class RenderFacility(
    val id: String,
    val name: String,
    val kind: String,
    val hubDialogueId: String? = null,
    val hubNpcId: String? = null,
)

data class RenderLanding(val targetId: String, val requestTick: Long)

data class RenderLocation(
    val kind: RenderLocationKind = RenderLocationKind.SPACE,
    val systemId: String = "",
    val planetId: String? = null,
    val facilityId: String? = null,
    val facilities: List<RenderFacility> = emptyList(),
    val landableTargetIds: List<String> = emptyList(),
    val pendingLanding: RenderLanding? = null,
)

data class RenderPlayer(
    val playerId: String,
    val name: String,
    val reputation: Map<String, Int> = emptyMap(),
)

data class RenderInteraction(
    val credits: Long,
    val player: RenderPlayer? = null,
    val dialogue: RenderDialogue? = null,
    val activities: List<RenderActivitySummary> = emptyList(),
    val market: RenderMarket? = null,
    /** Топливо галактического прыжка; null — клиент не знает запаса. */
    val fuel: RenderFuel? = null,
    /** Трюм: занятые единицы груза и вместимость корпуса. */
    val cargo: RenderCargo? = null,
)

/** Занятость трюма в единицах груза (`cargoCapacity` корпуса). */
data class RenderCargo(
    val used: Int,
    val capacity: Int,
)

/** Запас топлива для прыжков. [canRefuel] — игрок в порту и бак не полон. */
data class RenderFuel(
    val amount: Int,
    val capacity: Int,
    val refuelCost: Long = 0,
    val canRefuel: Boolean = false,
)

data class RenderMarket(
    val offers: List<RenderMarketOffer> = emptyList(),
)

data class RenderMarketOffer(
    val templateId: String,
    val kind: String,
    val price: Long,
    val ownedCount: Int,
    val canBuy: Boolean,
    val stock: Int? = null,
    val sellPrice: Long = 0,
    val sellableInstanceIds: List<String> = emptyList(),
)

data class RenderDialogue(
    val sessionId: String,
    val dialogueId: String,
    val npcId: String,
    val title: String,
    val speaker: String,
    val body: String,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val terminal: Boolean = false,
)

data class RenderChoice(val id: String, val text: String, val enabled: Boolean = true)

enum class RenderActivityStatus { AVAILABLE, ACTIVE, READY_TO_TURN_IN }

data class RenderActivitySummary(
    val activityId: String,
    val title: String,
    val body: String = "",
    val objective: String? = null,
    val status: RenderActivityStatus,
    val readyToTurnIn: Boolean = false,
    val canAccept: Boolean = false,
    val canTurnIn: Boolean = false,
    val currentStepId: String? = null,
    val progress: Int = 0,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val reward: RenderReward = RenderReward(),
)

data class RenderReward(
    val credits: Long = 0,
    val items: List<RenderItemReward> = emptyList(),
    val reputation: Map<String, Int> = emptyMap(),
    val unlocks: List<String> = emptyList(),
    val nextActivityIds: List<String> = emptyList(),
)

data class RenderItemReward(val itemId: String, val count: Int)

sealed interface RenderServerMessage

data class RenderSnapshot(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val tick: Long,
    val systemId: String,
    val worldPhase: RenderWorldPhase,
    val ships: List<RenderShip>,
    val bodies: List<RenderBody>,
    val combat: RenderCombat? = null,
    val location: RenderLocation = RenderLocation(),
    val interaction: RenderInteraction? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val jumpPoints: List<RenderJumpPoint> = emptyList(),
    /** Звезда в центре системы; null — клиент рисует только тела. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val star: RenderStar? = null,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT,
    /**
     * Необязательный floating origin для camera-relative рендера космоса.
     * Аддитивное поле schema v1: старые снапшоты декодируются с `null`.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val renderOrigin: RenderOrigin? = null,
    /**
     * Необязательный фиксированный коэффициент «метров на единицу карты»
     * для космической сцены. `null` — легаси-единицы клиента.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val spaceUnit: Double? = null,
) : RenderServerMessage

data class RenderCommand(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val kind: RenderCommandKind,
    val x: Int? = null,
    val y: Int? = null,
    val slotIndex: Int? = null,
    val targetId: String? = null,
    val sessionId: String? = null,
    val choiceId: String? = null,
    val quantity: Int? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND,
)

data class CommandAck(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val accepted: Boolean,
    val code: String? = null,
    val message: String? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND_ACK,
) : RenderServerMessage

data class RenderProtocolError(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val code: String,
    val message: String,
    val type: RenderMessageType = RenderMessageType.PROTOCOL_ERROR,
) : RenderServerMessage

/**
 * Изменение одного корабля внутри дельты.
 *
 * Передаются только поля, которые могут меняться на тике. Паспорт корабля
 * (id, modelId, maxHullHp, modules, weapons) в дельту не входит: он приходит
 * полным снапшотом и живёт на клиенте до его смены.
 */
data class RenderShipDelta(
    val id: String,
    val position: RenderPoint? = null,
    val heading: Double? = null,
    val speed: Double? = null,
    val hullHp: Int? = null,
    val shieldHp: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val autopilotTarget: RenderPoint? = null,
    /** `true` — поле `autopilotTarget` в этой дельте задано и его надо заменить. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsAutopilot: Boolean = false,
)

/**
 * Дельта полного [RenderSnapshot].
 *
 * ## Зачем
 *
 * Полный снапшот на 40 000 кораблях упирается в лимит строки TCP-сообщения
 * (8 388 608 байт) раньше, чем в возможности GPU. Дельта снимает этот
 * потолок: на тике меняются позиции и HP, а не модель и не модули.
 *
 * ## Правило применения
 *
 * Клиент обязан держать последний полный снапшот по `baseSequence`.
 * Дельта на неизвестную базовую последовательность не применяется — клиент
 * запрашивает полный снапшот. Это же правило спасает после переподключения.
 *
 * @param baseSequence `sequence` полного снапшота, к которому применима дельта
 * @param removedShipIds корабли, покинувшие систему с прошлого полного снапшота
 * @param addedShips корабли, вошедшие в систему; приходят целиком
 */
data class RenderSnapshotDelta(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val baseSequence: Long,
    val tick: Long,
    val ships: List<RenderShipDelta> = emptyList(),
    val addedShips: List<RenderShip> = emptyList(),
    val removedShipIds: List<String> = emptyList(),
    val combat: RenderCombat? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsCombat: Boolean = false,
    val location: RenderLocation? = null,
    val interaction: RenderInteraction? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsInteraction: Boolean = false,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT_DELTA,
) : RenderServerMessage
