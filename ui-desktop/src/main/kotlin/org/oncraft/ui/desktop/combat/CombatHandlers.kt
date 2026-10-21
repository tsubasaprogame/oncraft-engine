package org.oncraft.ui.desktop.combat

import org.oncraft.app.slices.root.RootSlices
import org.oncraft.app.system.SystemSession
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
 * Фазовая машина `IDLE -> PLANNING -> RESOLVING` живёт в [SystemSession];
 * этот файл только связывает её с кнопками и камерой.
 */
internal object CombatHandlers {

    /**
     * Сессия текущей системы или `null`, если игрок не в космосе.
     *
     * Возвращает именно [SystemSession], потому что фазовая машина и боевые
     * команды есть только у неё, а не у интерфейса `FlightSession`.
     */
    fun resolveSession(root: RootSlices, screen: Screen): SystemSession? {
        val systemScreen = screen as? Screen.System ?: return null
        return root.session.sessionLoader(systemScreen.systemId) as? SystemSession
    }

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
    ) {
        val session = resolveSession(root, screen)
        if (session != null) {
            when (session.worldPhase) {
                WorldPhase.RESOLVING -> {
                    worldState.autoContinue = false
                    session.requestPauseAfterTurn()
                }
                WorldPhase.PLANNING -> session.startTurn()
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
    fun autoContinueTurn(worldState: SystemViewState, session: SystemSession?) {
        if (worldState.autoContinue && session != null) {
            session.tryAutoContinueTurn()
        }
    }

    /**
     * Прерывание боя по Space: применяется только в PLANNING,
     * чтобы не рвать уже разрешающийся такт.
     */
    fun abortCombatIfRequested(
        worldState: SystemViewState,
        session: SystemSession?,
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
