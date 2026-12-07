package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import org.oncraft.entity.model.Coordinates

/**
 * Тип цели побега для FleeFrom.
 * TD-81 (Фикс Landing Bug).
 */
enum class FleeTargetKind {
    HANGAR,  // Станция/планета (посадка)
    JUMP     // Jump point (межсистемный переход)
}

/**
 * Цель NPC — что он делает в данный момент.
 * Sealed interface для Jackson-сериализации с discriminator.
 * TD-78 Step 1.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(NpcGoal.Idle::class, name = "Idle"),
    JsonSubTypes.Type(NpcGoal.TravelTo::class, name = "TravelTo"),
    JsonSubTypes.Type(NpcGoal.Patrol::class, name = "Patrol"),
    JsonSubTypes.Type(NpcGoal.FleeFrom::class, name = "FleeFrom"),
    JsonSubTypes.Type(NpcGoal.DockAt::class, name = "DockAt"),
    JsonSubTypes.Type(NpcGoal.Escort::class, name = "Escort"),
    JsonSubTypes.Type(NpcGoal.WaitAt::class, name = "WaitAt"),
    JsonSubTypes.Type(NpcGoal.Landing::class, name = "Landing"),
    JsonSubTypes.Type(NpcGoal.WaitInHangar::class, name = "WaitInHangar"),
    JsonSubTypes.Type(NpcGoal.Takeoff::class, name = "Takeoff"),
    JsonSubTypes.Type(NpcGoal.Pursue::class, name = "Pursue"),
    JsonSubTypes.Type(NpcGoal.JumpTo::class, name = "JumpTo")
)
sealed interface NpcGoal {
    /**
     * NPC ничего не делает — стоит на месте.
     */
    data object Idle : NpcGoal

    /**
     * NPC летит к объекту (планете, станции).
     * @property initialDistance дистанция до цели в момент выдачи цели.
     *   null = цель только что выдана, дистанция ещё не зафиксирована (TD-78 Step 7).
     *   Используется для правила «докинг только если NPC реально приблизился»:
     *   предотвращает мгновенный докинг при спавне рядом со станцией.
     */
    data class TravelTo(
        @JsonProperty("objectId") val objectId: String,
        @JsonProperty("initialDistance") val initialDistance: Double? = null
    ) : NpcGoal

    /**
     * NPC патрулирует по заданным точкам (циклично).
     */
    data class Patrol(
        @JsonProperty("waypoints") val waypoints: List<Coordinates>
    ) : NpcGoal

    /**
     * NPC убегает от корабля (уклонение).
     * TD-81 (Фикс Landing Bug): теперь FleeFrom хранит цель побега (targetObjectId),
     * чтобы не триггерить Landing на случайных ангарах по пути.
     * @property shipId ID корабля-угрозы
     * @property targetObjectId ID цели побега (станция/планета/jump point), null = старое поведение
     * @property targetKind тип цели побега (HANGAR или JUMP)
     */
    data class FleeFrom(
        @JsonProperty("shipId") val shipId: String,
        @JsonProperty("targetObjectId") val targetObjectId: String? = null,
        @JsonProperty("targetKind") val targetKind: FleeTargetKind = FleeTargetKind.HANGAR
    ) : NpcGoal

    /**
     * NPC пристыковывается к станции с целью (ремонт, заправка, торговля).
     */
    data class DockAt(
        @JsonProperty("stationId") val stationId: String,
        @JsonProperty("reason") val reason: DockReason
    ) : NpcGoal

    /**
     * NPC эскортирует другой корабль.
     */
    data class Escort(
        @JsonProperty("shipId") val shipId: String
    ) : NpcGoal

    /**
     * NPC ожидает у объекта до указанного тика.
     */
    data class WaitAt(
        @JsonProperty("objectId") val objectId: String,
        @JsonProperty("untilTick") val untilTick: Long
    ) : NpcGoal

    /**
     * TD-79b: NPC садится — «обязательство на ход».
     * Выдаётся из DockAt. НЕ прерывается (ход нельзя отменить):
     * если NPC атакован — AIPilot уклоняется, но goal остаётся Landing.
     * tick >= untilTick → SystemSession убирает ShipInSpace и переводит в ангар.
     * Убит раньше — Landing отменяется, PersistentInstance → DEAD.
     */
    data class Landing(
        @JsonProperty("targetObjectId") val targetObjectId: String,
        @JsonProperty("untilTick") val untilTick: Long
    ) : NpcGoal

    /**
     * TD-79b: NPC в ангаре, ждёт вылета.
     * tick >= untilTick → Takeoff.
     */
    data class WaitInHangar(
        @JsonProperty("untilTick") val untilTick: Long
    ) : NpcGoal

    /**
     * TD-79b: NPC вылетает из ангара к цели.
     * SystemSession создаёт ShipInSpace на сохранённых координатах,
     * затем goal → TravelTo(targetObjectId).
     */
    data class Takeoff(
        @JsonProperty("targetObjectId") val targetObjectId: String
    ) : NpcGoal

    /**
     * TD-78 Step 6 (MVP/заглушка): PIRATE преследует корабль-жертву.
     * Как TravelTo, но цель — движущийся корабль (shipId), а не объект.
     * @property shipId id корабля-жертвы в SystemState.
     * @property untilTick timeout преследования — если не догнал, ищет новую цель.
     */
    data class Pursue(
        @JsonProperty("shipId") val shipId: String,
        @JsonProperty("untilTick") val untilTick: Long
    ) : NpcGoal

    /**
     * TD-81 (Фикс 1): NPC уходит через jump point в другую систему (побег).
     * SystemSession при приближении к jump point (dist <= radius) ставит InTransit.
     */
    data class JumpTo(
        @JsonProperty("targetSystemId") val targetSystemId: String,
        @JsonProperty("jumpPointId") val jumpPointId: String
    ) : NpcGoal
}
