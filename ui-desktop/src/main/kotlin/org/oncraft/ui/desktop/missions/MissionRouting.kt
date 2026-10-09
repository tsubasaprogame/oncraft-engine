package org.oncraft.ui.desktop.missions

import org.oncraft.galaxy.model.Galaxy
import org.oncraft.mission.model.MissionObjective
import org.oncraft.mission.model.MissionState

/**
 * TD-73: маршрутизация миссий. Вынесено из Main.kt.
 *
 * Чистые функции без зависимости от Compose — покрыты юнит-тестами.
 */

/**
 * Человекочитаемое описание следующего шага миссии:
 * куда лететь или что делать. null — если шага нет.
 */
internal fun computeMissionDestination(
    active: MissionState.Active,
    galaxy: Galaxy?
): String? {
    if (galaxy == null) return null

    // Case 1: все objectives done — сдать
    if (active.allObjectivesDone && active.mission.returnToGiver) {
        val giverFacilityId = active.mission.giverFacilityId
        val giverSystemId = active.mission.giverSystemId
        val giverPlanetId = active.mission.giverPlanetId

        val sys = galaxy.systems[giverSystemId]
        val planet = sys?.planets?.find { it.id == giverPlanetId }
        val facility = planet?.facilities?.find { it.id == giverFacilityId }

        if (facility != null) return "сдать в ${facility.name}"
        if (planet != null) return "сдать на ${planet.name}"
        if (sys != null) return "сдать в ${sys.name}"
        return "сдать"
    }

    // Case 2: есть next objective — куда лететь/что делать
    val next = active.nextObjective ?: return null
    return when (next) {
        is MissionObjective.VisitSystem -> {
            val sys = galaxy.systems[next.systemId]
            if (sys != null) "лететь в ${sys.name}" else "лететь"
        }
        is MissionObjective.VisitPlanet -> {
            for (s in galaxy.systems.values) {
                val p = s.planets.find { it.id == next.planetId }
                if (p != null) return "лететь на ${p.name}"
            }
            "лететь"
        }
        is MissionObjective.VisitFacility -> {
            for (s in galaxy.systems.values) {
                for (p in s.planets) {
                    val f = p.facilities.find { it.id == next.facilityId }
                    if (f != null) return "лететь в ${f.name}"
                }
            }
            "лететь"
        }
        is MissionObjective.CollectItem -> "собрать ${next.templateId}"
        is MissionObjective.CompleteQuest -> "выполнить квест"
        is MissionObjective.CompleteQuestChain -> "выполнить цепочку"
    }
}

/**
 * id системы, в которую нужно лететь для следующего шага миссии.
 * null — если шаг не требует перелёта.
 */
internal fun missionNextSystem(
    active: MissionState.Active,
    galaxy: Galaxy
): String? {
    // Case 1: всё готово — сдавать у giver'а
    if (active.allObjectivesDone && active.mission.returnToGiver) {
        return active.mission.giverSystemId.ifBlank { null }
    }

    // Case 2: next objective
    val next = active.nextObjective ?: return null
    return when (next) {
        is MissionObjective.VisitSystem -> next.systemId
        is MissionObjective.VisitPlanet -> {
            for (sys in galaxy.systems.values) {
                if (sys.planets.any { it.id == next.planetId }) return sys.id
            }
            null
        }
        is MissionObjective.VisitFacility -> {
            for (sys in galaxy.systems.values) {
                for (p in sys.planets) {
                    if (p.facilities.any { it.id == next.facilityId }) return sys.id
                }
            }
            null
        }
        else -> null  // CollectItem, CompleteQuest — нет системы
    }
}
