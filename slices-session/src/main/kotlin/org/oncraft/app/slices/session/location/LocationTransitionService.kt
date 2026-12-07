package org.oncraft.app.slices.session.location

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.session.api.FlightSession
import org.oncraft.session.api.WorldPhase
import org.oncraft.space.model.Facility
import org.oncraft.tick.model.GameTime

class LocationTransitionService(
    private val galaxy: GalaxyEngineAPI,
    private val transitionMutex: Mutex = Mutex(),
    private val sessionLoader: (String) -> FlightSession?,
) {
    suspend fun plan(targetId: String): Result<LandingPlan> =
        transitionMutex.withLock { planLocked(targetId) }

    suspend fun completeLanding(targetId: String): Result<GalaxyState> =
        transitionMutex.withLock { completeLandingLocked(targetId) }

    suspend fun takeoff(): Result<GalaxyState> =
        transitionMutex.withLock { takeoffLocked() }

    suspend fun enterFacility(facilityId: String): Result<Facility> =
        transitionMutex.withLock { galaxy.enterFacility(facilityId, currentSessionTick()) }

    suspend fun leaveFacility(): Result<GalaxyState> =
        transitionMutex.withLock { galaxy.exitFacility(currentSessionTick()) }

    private suspend fun planLocked(targetId: String): Result<LandingPlan> {
        val state = when (val current = currentSpace()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val session = sessionLoader(state.currentSystemId)
            ?: return failure("No flight session for system ${state.currentSystemId}")
        val approach = session.nearestLandingPoint(targetId)
            ?: return failure("No landing point for target $targetId")
        val parentPlanetId = session.map.planets
            .firstOrNull { planet -> planet.moons.any { moon -> moon.id == targetId } }
            ?.id

        when (val requested = session.requestLanding(targetId, approach)) {
            is Result.Failure -> return requested
            is Result.Success -> Unit
        }
        if (session.pendingPlayerDocking == null && session.worldPhase == WorldPhase.PLANNING) {
            when (val turn = session.startTurn()) {
                is Result.Failure -> return turn
                is Result.Success -> Unit
            }
        }
        return Result.Success(
            LandingPlan(
                systemId = state.currentSystemId,
                targetId = targetId,
                parentPlanetId = parentPlanetId,
                approach = approach,
            ),
        )
    }

    private suspend fun completeLandingLocked(targetId: String): Result<GalaxyState> {
        val state = when (val current = currentSpace()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val session = sessionLoader(state.currentSystemId)
            ?: return failure("No flight session for system ${state.currentSystemId}")
        val pending = session.pendingPlayerDocking
        if (pending != null && pending.targetId != targetId) {
            session.cancelLanding()
            return failure("Pending landing target mismatch: ${pending.targetId}")
        }
        if (!session.canLand(targetId)) {
            session.cancelLanding()
            return failure("Cannot land on $targetId from the current position")
        }
        if (session.inCombat) {
            when (val combat = session.endCombat()) {
                is Result.Failure -> {
                    session.cancelLanding()
                    return combat
                }
                is Result.Success -> Unit
            }
        }
        when (val cleared = session.clearAutopilot()) {
            is Result.Failure -> {
                session.cancelLanding()
                return cleared
            }
            is Result.Success -> Unit
        }
        val landed = when (val result = galaxy.land(targetId, session.gameTime.tick)) {
            is Result.Failure -> {
                session.cancelLanding()
                return result
            }
            is Result.Success -> result.value
        }
        when (val teleported = session.teleportPlayerTo(targetId)) {
            is Result.Failure -> return teleported
            is Result.Success -> Unit
        }
        session.consumePendingPlayerDocking()
        session.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())
        return Result.Success(landed)
    }

    private suspend fun takeoffLocked(): Result<GalaxyState> {
        val state = when (val current = galaxy.current()) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        val session = sessionLoader(state.currentSystemId)
            ?: return failure("No flight session for system ${state.currentSystemId}")
        val space = when (val result = galaxy.takeOff(session.gameTime.tick)) {
            is Result.Failure -> return result
            is Result.Success -> result.value
        }
        session.advanceTime(GameTime.SECONDS_PER_HOUR.toDouble())
        return Result.Success(space)
    }

    /**
     * Тик активной системы. Нужен событиям входа/выхода из заведения:
     * у [GalaxyEngineAPI.enterFacility]/[GalaxyEngineAPI.exitFacility]
     * нет собственного состояния тика. Если сессии нет (ошибка/загрузка),
     * остаётся 0 — метка детерминирована, а событие в этом случае не публикуется.
     */
    private suspend fun currentSessionTick(): Long {
        val state = (galaxy.current() as? Result.Success)?.value ?: return 0L
        return sessionLoader(state.currentSystemId)?.gameTime?.tick ?: 0L
    }

    private suspend fun currentSpace(): Result<GalaxyState> {
        val current = galaxy.current()
        val state = when (current) {
            is Result.Failure -> return current
            is Result.Success -> current.value
        }
        if (state.currentPlanetId != null || state.currentFacilityId != null) {
            return Result.Failure(
                OnCraftError.WrongLocation("Landing requires the player to be in space"),
            )
        }
        return current
    }

    private fun failure(message: String): Result.Failure =
        Result.Failure(OnCraftError.EngineError(message))
}
