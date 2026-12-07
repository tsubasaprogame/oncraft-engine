package org.oncraft.combat.model.ai

import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.world.engine.InstanceRegistry
import org.oncraft.world.model.NpcGoal
import org.oncraft.world.model.NpcRole
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.ReputationSnapshot

/**
 * TD-81 (Utility AI, этап 6.1): тип «рассмотрения» (consideration).
 * ordinal используется для детерминированного tie-breaking (меньший ordinal выигрывает).
 */
enum class ConsiderationType { TRADE, FLEE, PURSUE, PATROL, DEFEND, IDLE }

/**
 * TD-81: «я» NPC — корабль + состояние + роль.
 * Отделено от окружения, чтобы considerations читали только нужное.
 */
data class NpcSelf(
    val ship: ShipInSpace,
    val state: NpcState,
    val role: NpcRole
)

/**
 * TD-81: снимок окружения NPC для принятия решения.
 *
 * Чистые данные — considerations не ходят в реестры/сессии сами.
 * Задел под TD-80 (репутация/экономика/бой): поля hp/cargo/credits/reputation
 * пока не заполняются (null/пусто), места в score() помечены TODO.
 *
 * **2026-10-25:** `hp`, `credits` и `skills` теперь читаются considerations —
 * раненый NPC убегает, бедный торгует, хороший пилот охотнее патрулирует.
 *
 * @param currentGoal текущий goal NPC (для гистерезиса — Q2/Q3)
 */
data class NpcContext(
    val self: NpcSelf,
    val system: StarSystem,
    val systemState: SystemState,
    val nearby: List<ShipInSpace>,
    val tick: Long,
    val currentGoal: NpcGoal = self.state.goal,
    // --- задел (TD-80), пока не заполняется ---
    /**
     * Текущий HP корпуса. Заполняется в `NpcBehavior` из `self.ship.ship.hullHp`.
     * null — данных нет (консервативно: считаем целым).
     */
    val hp: Int? = null,
    val cargo: Map<String, Int> = self.state.cargo,
    val credits: Int = self.state.credits,
    val reputation: ReputationSnapshot = ReputationSnapshot.empty(),
    /**
     * Максимальный HP корпуса — база для оценки «насколько ранен».
     * null — неизвестно, тогда доля HP не считается.
     */
    val maxHp: Int? = null,
    /**
     * Навыки пилота из `PilotBlueprint.skills` ("piloting", "trading", ...).
     * Пусто — NPC без blueprint пилота, все бонусы равны нулю.
     */
    val skills: Map<String, Int> = emptyMap(),
    /** Реестр инстансов (для ролей/состояний соседей). Q1: зависимости — через контекст. */
    val registry: InstanceRegistry? = null,
    /** Функция враждебности фракций (data-driven). TD-81 Step A: единый источник. */
    val isHostile: ((String?, String?) -> Boolean)? = null,
    /** Seeded RNG (детерминизм выбора цели). */
    val rng: kotlin.random.Random = kotlin.random.Random(0)
) {
    /** Флаг «в flee» из состояния NPC (гистерезис FleeConsideration). */
    val fleeing: Boolean get() = self.state.isFleeing

    /**
     * Доля HP корпуса (0..1) или null, если данных нет.
     *
     * Единая точка для considerations: иначе каждая считала бы свою формулу
     * и пороги разъезжались бы.
     */
    val hpFraction: Float?
        get() {
            val cur = hp ?: return null
            val max = maxHp ?: return null
            if (max <= 0) return null
            return (cur.toFloat() / max).coerceIn(0f, 1f)
        }

    /** Значение навыка (0, если навыка нет). */
    fun skill(name: String): Int = skills[name] ?: 0

    /** Роль соседнего корабля из реестра (null, если реестра/состояния нет). */
    fun roleOf(shipId: String): NpcRole? = registry?.getState(shipId)?.role

    /** Состояние соседнего корабля (null, если нет). */
    fun stateOf(shipId: String): NpcState? = registry?.getState(shipId)

    /** Враждебны ли две фракции (data-driven). null-функция → false. */
    fun hostile(factionA: String?, factionB: String?): Boolean =
        isHostile?.invoke(factionA, factionB) ?: false
}
