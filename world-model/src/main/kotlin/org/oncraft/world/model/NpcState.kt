package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Состояние NPC — runtime данные, не хранящиеся в blueprint.
 * Сохраняется в PersistentInstance.overrides через NpcOverrides.
 * TD-78 Step 1.
 */
data class NpcState(
    @JsonProperty("role") val role: NpcRole = NpcRole.CIVILIAN,
    @JsonProperty("goal") val goal: NpcGoal = NpcGoal.Idle,
    @JsonProperty("cargo") val cargo: Map<String, Int> = emptyMap(),
    @JsonProperty("credits") val credits: Int = 0,
    @JsonProperty("homeObjectId") val homeObjectId: String? = null,
    @JsonProperty("busyUntilTick") val busyUntilTick: Long = 0,
    /**
     * TD-79b (фикс A): последний goal, для которого был поставлен waypoint.
     * Нужен, чтобы НЕ перезаписывать targetCoordinates каждый тик — иначе автопилот
     * не может «прибыть» (обнулить цель), и корабль осциллирует вокруг цели.
     * nullptr = waypoint ещё не ставился.
     */
    @JsonProperty("lastWaypointGoal") val lastWaypointGoal: NpcGoal? = null,
    /**
     * TD-79b-anim: тик, когда goal сменился на Landing или Takeoff.
     * Используется UI для alpha-анимации (прозрачность без shrink).
     */
    @JsonProperty("phaseStartTick") val phaseStartTick: Long = 0L
) {
    /**
     * Флаг, что состояние изменилось и нужен flush в overrides.
     * Не сериализуется — только runtime индикатор.
     */
    @get:JsonIgnore
    var dirty: Boolean = false
        private set

    /**
     * Пометить состояние как dirty (изменённое).
     */
    fun markDirty(): NpcState = apply { dirty = true }

    /**
     * Сбросить dirty флаг (после flush).
     */
    fun clearDirty(): NpcState = apply { dirty = false }
}
