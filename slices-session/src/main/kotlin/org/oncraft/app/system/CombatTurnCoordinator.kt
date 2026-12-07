package org.oncraft.app.system

import org.oncraft.combat.model.CombatPhase
import org.oncraft.combat.model.CombatState
import org.oncraft.combat.model.Shot
import org.oncraft.combat.model.Shot as CombatShot
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState

/**
 * Резолв одного боевого хода.
 *
 * ## Модель, как в TD-63 и TD-109c
 *
 * Игра выглядит реалтаймовой, но пошаговая. Ход — `resolutionTicksTotal`
 * тиков. Первый тик хода делает выстрелы: все стрельбы собираются в один
 * пул, сортируются по инициативе и раскладываются по сетке равных
 * интервалов. Остальные тики только двигают мир и считают урон с течением
 * времени; новые выстрелы не выпускаются.
 *
 * ## Почему вынесено из `SystemSession`
 *
 * Резолв — это чистая функция от `(state, combatState, tick)` в
 * `(state', combatState')`. Ему нужны движок стрельбы, карта и прочность
 * модулей, но **не** нужны фаза мира, автопилот, лут и торговля. Держать
 * его в классе на 1450 строк значило смешивать боевой ход с навигацией.
 *
 * ## Что остаётся в сессии
 *
 * Сессия владеет **переходами фаз**: `startTurn`, `startCombat`,
 * `endCombat`, `pauseAfterTurn`. Координатор не решает, чей сейчас ход
 * и когда он начинается — он исполняет ровно один тик уже начатого хода.
 */
class CombatTurnCoordinator(
    private val engine: org.oncraft.combat.engine.CombatEngine,
    private val map: StarSystem,
    private val weaponResolver: () -> org.oncraft.combat.model.WeaponResolver,
    private val moduleDurability: (String) -> Int?,
    private val schedulerTick: (Int, SystemState) -> SystemState,
) {

    /** Результат тика боевого хода. */
    data class Step(
        /** Состояние после выстрелов, но до периодических задач. */
        val firedState: SystemState,
        /** Состояние после задач: его и надо применять к миру. */
        val state: SystemState,
        /** Обновлённый боевой контекст. */
        val combat: CombatState,
        /** Выстрелы этого хода. */
        val shots: List<CombatShot>,
        /** Тик был последним в ходе. */
        val turnFinished: Boolean,
    )

    /**
     * Исполнить один тик хода.
     *
     * @param state состояние до тика
     * @param combat боевой контекст; должен быть в фазе `RESOLVING`
     */
    fun step(state: SystemState, combat: CombatState): Step {
        val firstTickOfTurn = combat.tickRemaining == combat.resolutionTicksTotal

        // resolveFire вызывается ровно один раз за ход: он собирает пул
        // выстрелов и раскладывает их по сетке TD-109c.
        val fired: SystemState
        val shots: List<CombatShot>
        if (firstTickOfTurn) {
            val resolved = engine.resolveFire(
                systemState = state,
                plans = combat.plans,
                weaponResolver = weaponResolver(),
                map = map,
                // TD-109c: окно залпа — вся фаза RESOLVING.
                resolutionTicksTotal = combat.resolutionTicksTotal,
                moduleDurability = moduleDurability,
            )
            fired = resolved.first
            shots = resolved.second
        } else {
            fired = state
            shots = combat.lastShots
        }

        val remaining = (combat.tickRemaining - 1).coerceAtLeast(0)
        // TD-88: один путь исполнения периодических задач, без веток в сессии.
        val afterTasks = schedulerTick(state.tick.toInt(), fired)

        val finished = remaining == 0
        var updated = combat.copy(
            systemState = afterTasks,
            tickRemaining = remaining,
            lastShots = shots,
        )
        for (shot in shots) {
            updated = updated.withLastAttacker(shot.targetId, shot.shooterId)
        }
        if (finished) {
            updated = updated.copy(
                phase = CombatPhase.PLANNING,
                turnNumber = combat.turnNumber + 1,
                plans = combat.plans.mapValues { (_, plan) -> plan.cleared() },
                lastShots = emptyList(),
            )
        }

        return Step(
            firedState = fired,
            state = afterTasks,
            combat = updated,
            shots = if (finished) emptyList() else shots,
            turnFinished = finished,
        )
    }
}
