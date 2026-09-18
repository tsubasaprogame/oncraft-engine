package org.oncraft.mission.engine

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.mission.model.Mission

/**
 * Реестр всех миссий в игре. Заполняется при загрузке.
 */
class MissionRegistry {
    private val missions = mutableMapOf<String, Mission>()

    fun register(mission: Mission) {
        missions[mission.id] = mission
    }

    fun get(id: String): Mission? = missions[id]

    fun require(id: String): Result<Mission> =
        missions[id]?.let { Result.Success(it) }
            ?: Result.Failure(OnCraftError.MissionNotFound("Mission not found: $id"))

    fun all(): List<Mission> = missions.values.toList()

    fun byGiver(systemId: String, planetId: String, facilityId: String): List<Mission> =
        missions.values.filter {
            it.giverSystemId == systemId
                && it.giverPlanetId == planetId
                && it.giverFacilityId == facilityId
        }

    fun size(): Int = missions.size
    fun clear() { missions.clear() }
}
