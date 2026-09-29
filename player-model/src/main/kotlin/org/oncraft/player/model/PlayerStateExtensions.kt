package org.oncraft.player.model

import org.oncraft.inventory.model.Inventory
import org.oncraft.mission.model.MissionLog
import org.oncraft.ship.model.ShipInstance

fun PlayerState.withCredits(newCredits: Long): PlayerState.Active {
    require(newCredits >= 0) { "Credits cannot be negative: $newCredits" }
    return (this as? PlayerState.Active)?.copy(credits = newCredits, version = version + 1)
        ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withInventory(newInventory: Inventory): PlayerState.Active {
    return (this as? PlayerState.Active)?.copy(
        inventory = newInventory,
        version = version + 1
    ) ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withReputation(factionId: String, value: Int): PlayerState.Active {
    require(factionId.isNotBlank()) { "Faction id must not be blank" }
    return (this as? PlayerState.Active)?.let { state ->
        val newReputation = state.reputation.toMutableMap()
        newReputation[factionId] = value
        state.copy(reputation = newReputation, version = state.version + 1)
    } ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withShip(ship: ShipInstance?): PlayerState.Active {
    return (this as? PlayerState.Active)?.let { state ->
        if (ship == null) {
            state.copy(
                ship = null,
                ships = emptyList(),
                activeShipId = null,
                version = state.version + 1
            )
        } else {
            val existing = state.ships.filter { it.id != ship.id }
            state.copy(
                ship = null,
                ships = existing + ship,
                activeShipId = ship.id,
                version = state.version + 1
            )
        }
    } ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withActiveShip(shipId: String?): PlayerState.Active {
    return (this as? PlayerState.Active)?.let { state ->
        require(shipId == null || state.ships.any { it.id == shipId }) {
            "Ship '$shipId' not in hangar"
        }
        state.copy(activeShipId = shipId, version = state.version + 1)
    } ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withLocale(locale: String): PlayerState.Active {
    require(locale in listOf("en", "ru")) { "Unsupported locale: $locale (use 'en' or 'ru')" }
    return (this as? PlayerState.Active)?.copy(locale = locale, version = version + 1)
        ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.nextVersion(): PlayerState.Active {
    return (this as? PlayerState.Active)?.copy(version = version + 1)
        ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withMissionLog(newLog: MissionLog): PlayerState.Active {
    return (this as? PlayerState.Active)?.copy(
        missionLog = newLog,
        version = version + 1
    ) ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withBrokenRefs(refs: List<String>): PlayerState.Active {
    return (this as? PlayerState.Active)?.copy(
        brokenRefs = refs,
        version = version + 1
    ) ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withActivities(activities: org.oncraft.activity.model.ActivityState): PlayerState.Active {
    return (this as? PlayerState.Active)?.copy(
        activities = activities,
        version = version + 1
    ) ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}
