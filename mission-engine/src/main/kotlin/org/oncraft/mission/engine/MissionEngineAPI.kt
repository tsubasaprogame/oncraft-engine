package org.oncraft.mission.engine

import org.oncraft.core.errors.Result
import org.oncraft.event.model.GameEvent
import org.oncraft.mission.model.Mission
import org.oncraft.mission.model.MissionLog
import org.oncraft.mission.model.MissionState

/**
 * Интерфейс движка миссий.
 */
interface MissionEngineAPI {

    /** Все доступные миссии у конкретного гейзера. */
    fun availableAt(
        systemId: String,
        planetId: String,
        facilityId: String,
        progress: PlayerProgress
    ): List<Mission>

    /** Принять миссию. */
    fun accept(missionId: String, progress: PlayerProgress): Result<MissionLog>

    /** Обновить прогресс по событию. Возвращает новый MissionLog. */
    fun progress(event: GameEvent): MissionLog

    /** Сдать миссию (если все objectives done). */
    fun complete(missionId: String): Result<MissionLog>

    /** Текущий журнал. */
    fun log(): MissionLog

    /** Восстановить из сохранения. */
    fun restore(log: MissionLog)
}
