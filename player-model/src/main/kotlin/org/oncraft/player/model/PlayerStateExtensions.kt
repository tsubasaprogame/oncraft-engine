package org.oncraft.player.model

fun PlayerState.withCredits(newCredits: Long): PlayerState.Active {
    require(newCredits >= 0) { "Credits cannot be negative: $newCredits" }
    return (this as? PlayerState.Active)?.copy(credits = newCredits, version = version + 1)
        ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withItem(itemId: String, qty: Int): PlayerState.Active {
    require(itemId.isNotBlank()) { "Item id must not be blank" }
    require(qty >= 0) { "Quantity cannot be negative: $qty" }
    return (this as? PlayerState.Active)?.let { state ->
        val newInventory = state.inventory.toMutableMap()
        if (qty == 0) {
            newInventory.remove(itemId)
        } else {
            newInventory[itemId] = qty
        }
        state.copy(inventory = newInventory, version = state.version + 1)
    } ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withReputation(factionId: String, value: Int): PlayerState.Active {
    require(factionId.isNotBlank()) { "Faction id must not be blank" }
    return (this as? PlayerState.Active)?.let { state ->
        val newReputation = state.reputation.toMutableMap()
        newReputation[factionId] = value
        state.copy(reputation = newReputation, version = state.version + 1)
    } ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
}

fun PlayerState.withShip(shipId: String): PlayerState.Active {
    require(shipId.isNotBlank()) { "Ship id must not be blank" }
    return (this as? PlayerState.Active)?.copy(shipId = shipId, version = version + 1)
        ?: throw IllegalStateException("Cannot mutate non-Active PlayerState")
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
