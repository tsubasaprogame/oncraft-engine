package org.oncraft.ship.model

import org.oncraft.template.model.ShipTemplate
import java.util.UUID

object ShipFactory {

    fun newId(): String = UUID.randomUUID().toString()

    fun create(
        template: ShipTemplate,
        customName: String? = null
    ): ShipInstance = ShipInstance(
        id = newId(),
        templateId = template.id,
        name = customName ?: template.name,
        hullHp = template.hullHp,
        maxHullHp = template.hullHp,
        shieldHp = template.shieldHp,
        maxShieldHp = template.shieldHp,
        fuel = template.maxFuel.toDouble(),
        maxFuel = template.maxFuel.toDouble(),
        cargoCapacity = template.cargoCapacity,
        speed = template.speed,
        stats = template.stats
    )
}
