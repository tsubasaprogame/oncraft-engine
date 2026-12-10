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
    @JsonProperty("phaseStartTick") val phaseStartTick: Long = 0L,
    /**
     * TD-78 Step 6 (MVP): МИРНАЯ агрессия NPC (поиск добычи у пирата).
     * Отдельно от боевой `AiProfile.aggression` (та управляет боем через AIPilot).
     * Задаётся seeded-RNG при спавне (rng.nextFloat()).
     * < 0.5 — мирный (пират летает как торговец), >= 0.5 — охотник.
     *
     * // TODO: TD-80 reputation — per-pirate aggression via reputation.
     * //   (сейчас используется как gate: raidTendency >= 0.5 — охотник).
     */
    @JsonProperty("raidTendency") val raidTendency: Float = 0.5f,
    /**
     * TD-78 Step 6 (фикс 4): гистерезис flee у торговца.
     * true — торговец сейчас убегает от пирата (состояние сохраняется между тиками,
     * чтобы не было flip-flop на границе THREAT_RADIUS).
     */
    @JsonProperty("isFleeing") val isFleeing: Boolean = false,
    /**
     * TD-86: reservation для convergence fix.
     * Если этот NPC — цель преследования пирата, здесь instanceId пирата.
     * Читается в PursueConsideration.findLoneTrader: цель, уже зарезервированная
     * другим пиратом (и reservation не протухла), не выбирается повторно.
     * null — цель свободна (или это не NPC-цель, напр. игрок).
     */
    @JsonProperty("reservedBy") val reservedBy: String? = null,
    /**
     * TD-86: тик, до которого reservation валидна.
     * Истекает сама — страховка на случай, если release не сработал
     * (NPC сменил goal в обход NpcBehavior, save/load, crash).
     * Значение: tick + PursueConsideration.PURSUE_TIMEOUT (300) в момент acquire.
     */
    @JsonProperty("reservationExpiresTick") val reservationExpiresTick: Long? = null,
    /**
     * TD-20.7a: прочность корпуса в процентах (0..100) для систем без игрока.
     *
     * В активной системе HP живёт в `ShipInstance.hullHp`, но в чужой системе
     * самого `ShipInstance` нет — есть только `NpcDescriptor`. При
     * материализации этот процент превращается обратно в абсолютные HP.
     * 100 — свежий корабль (дефолт, чтобы старые сейвы читались).
     */
    @JsonProperty("hullPercent") val hullPercent: Int = 100,
    /**
     * Последняя известная позиция NPC в системе (мировые координаты).
     *
     * Нужна, чтобы при выходе игрока из системы и повторном входе NPC
     * оказался там же, где был — иначе `SystemSpawner.populate` раскладывает
     * всех заново и мир «забывает» где кто стоял.
     *
     * Два Int-поля, а не `Coordinates`: `world-model` не зависит от
     * `:entity-model`, и тянуть его ради пары чисел незачем. null — позиция
     * ещё не записана (новый NPC или старый сейв).
     */
    @JsonProperty("lastX") val lastX: Int? = null,
    @JsonProperty("lastY") val lastY: Int? = null,
    /**
     * Вместимость трюма корабля на момент последней посадки — снимок
     * `ShipInstance.cargoCapacity`, как [hullPercent] для прочности.
     *
     * Пока NPC в космосе, источник правды — сам `ShipInstance`; при посадке
     * корабль исчезает из системы, и это поле сохраняет вместимость для
     * ангарной экономики. `0` — неизвестна (старый сейв или NPC ещё не
     * садился): покупки не выполняются, пока значение не обновится посадкой.
     */
    @JsonProperty("cargoCapacity") val cargoCapacity: Int = 0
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
