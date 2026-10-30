package org.oncraft.ui.desktop.combat

import org.oncraft.app.slices.root.RootSlices
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.system.state.ShipInSpace
import org.oncraft.ui.desktop.nav.Screen
import org.oncraft.ui.desktop.world.AppShellState
import org.oncraft.ui.desktop.world.SystemViewState

/**
 * Боевые действия из UI, вынесенные из `Main.kt`.
 *
 * Раньше каждый обработчик сам делал одно и то же:
 * `screen as? Screen.System` -> `sessionLoader(systemId)` -> `as? SystemSession`.
 * Этот трёхшаговый резолв повторялся в `onTurnClick`, центрировании камеры
 * и авто-продолжении хода. Здесь он один — [resolveSession].
 *
 * Фазовая машина `IDLE -> PLANNING -> RESOLVING` живёт в `SystemSession`;
 * этот файл только связывает её с кнопками и камерой.
 */
internal object CombatHandlers {

    /**
     * Сессия текущей системы или `null`, если игрок не в космосе.
     *
     * Возвращает интерфейс [FlightSession]: всё, что нужно бою (фаза, планы,
     * команды), объявлено в `:session-api`. Конкретный `SystemSession` здесь
     * больше не нужен — задача 0.2 (§5.12).
     */
    fun resolveSession(root: RootSlices, screen: Screen): FlightSession? {
        val systemScreen = screen as? Screen.System ?: return null
        return root.session.sessionLoader(systemScreen.systemId)
    }

    /**
     * Начать бой против корабля (SR2-модель: стреляешь — он отвечает).
     *
     * Если бой уже идёт — просто возвращает существующее состояние.
     */
    fun startCombat(
        root: RootSlices,
        appState: AppShellState,
        screen: Screen,
        enemyShipId: String,
    ): Boolean {
        val session = resolveSession(root, screen) ?: return false
        if (session.combatState != null) return true
        val started = session.startCombat(enemyShipId)
        appState.refreshPlayer()
        return started is org.oncraft.core.errors.Result.Success
    }

    /**
     * Назначить цель оружию из слота [slotIndex].
     *
     * Если бой ещё не начат — начинает его (первый выстрел = начало боя),
     * иначе игроку пришлось бы нажимать отдельную кнопку «в бой».
     */
    fun assignWeaponTargets(
        root: RootSlices,
        appState: AppShellState,
        screen: Screen,
        slotIndexes: List<Int>,
        targetShipId: String?,
    ): Boolean {
        val session = resolveSession(root, screen) ?: return false
        // Бой начинаем ОДИН раз до цикла: раньше startCombat вызывался
        // на каждый слот и дёргал refreshPlayer() посреди перебора —
        // следующие слоты попадали в пересозданное состояние.
        if (session.combatState == null) {
            if (targetShipId == null) return false
            session.startCombat(targetShipId)
        }
        var allOk = true
        slotIndexes.forEach { slotIndex ->
            val ok = session.combatSetWeaponTarget(slotIndex, targetShipId) is
                org.oncraft.core.errors.Result.Success
            if (!ok) allOk = false
        }
        appState.refreshPlayer()
        return allOk
    }

    /**
     * Назначить цель оружию из слота [slotIndex].
     *
     * Если бой ещё не начат — начинает его (первый выстрел = начало боя),
     * иначе игроку пришлось бы нажимать отдельную кнопку «в бой».
     */
    fun assignWeaponTarget(
        root: RootSlices,
        appState: AppShellState,
        screen: Screen,
        slotIndex: Int,
        targetShipId: String?,
    ): Boolean = assignWeaponTargets(
        root, appState, screen, listOf(slotIndex), targetShipId,
    )

    /**
     * Кнопка хода: в RESOLVING — прервать после текущего такта,
     * в PLANNING — запустить такт.
     *
     * Auto-continue при этом выключается: игрок явно попросил паузу.
     */
    fun onTurnClick(
        root: RootSlices,
        appState: AppShellState,
        worldState: SystemViewState,
        screen: Screen,
        onResume: () -> Unit = {},
    ) {
        val session = resolveSession(root, screen)
        if (session != null) {
            when (session.worldPhase) {
                WorldPhase.RESOLVING -> {
                    worldState.autoContinue = false
                    session.requestPauseAfterTurn()
                }
                WorldPhase.PLANNING -> resumeAfterTurnStart(
                    session.startTurn() is org.oncraft.core.errors.Result.Success,
                    onResume,
                )
            }
        }
        appState.refreshPlayer()
    }

    /**
     * Ближайший или самый дальний чужой корабль в системе.
     *
     * @param farthest `true` — самый дальний, `false` — ближайший
     */
    fun findEnemy(
        root: RootSlices,
        screen: Screen,
        farthest: Boolean,
    ): ShipInSpace? {
        val session = resolveSession(root, screen) ?: return null
        val player = session.playerShip() ?: return null
        val enemies = session.state.ships.values.filter { it.shipId != session.playerShipId }
        if (enemies.isEmpty()) return null

        val px = player.positionFloat.first
        val py = player.positionFloat.second
        fun distSq(s: ShipInSpace): Double {
            val dx = (s.positionFloat.first - px).toDouble()
            val dy = (s.positionFloat.second - py).toDouble()
            return dx * dx + dy * dy
        }
        return if (farthest) enemies.maxByOrNull { distSq(it) }
        else enemies.minByOrNull { distSq(it) }
    }

    /**
     * Авто-продолжение хода: при включённом Auto следующий такт стартует сам,
     * если игрок не просил паузу.
     */
    fun autoContinueTurn(
        worldState: SystemViewState,
        session: FlightSession?,
        onResume: () -> Unit = {},
    ) {
        if (worldState.autoContinue && session != null) {
            resumeAfterTurnStart(session.tryAutoContinueTurn(), onResume)
        }
    }

    /**
     * Прерывание боя по Space: применяется только в PLANNING,
     * чтобы не рвать уже разрешающийся такт.
     */
    fun abortCombatIfRequested(
        worldState: SystemViewState,
        session: FlightSession?,
        onCancelled: () -> Unit,
    ) {
        if (!worldState.pendingAbort || session == null) return
        val cs = session.combatState
        if (cs != null && cs.isPlanning) {
            session.endCombat()
            worldState.clearCombat()
            onCancelled()
        }
    }
}
