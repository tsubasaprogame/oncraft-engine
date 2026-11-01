package org.oncraft.ship.model

import org.oncraft.template.model.ShipTemplate
import org.oncraft.template.model.TemplateRegistry

class ShipResolver(
    private val templates: TemplateRegistry
) {
    fun template(ship: ShipInstance): ShipTemplate? =
        templates.get(ship.templateId) as? ShipTemplate

    fun displayName(ship: ShipInstance): String =
        ship.name.ifBlank {
            template(ship)?.name ?: ship.templateId
        }

    fun description(ship: ShipInstance): String =
        template(ship)?.description ?: ""
}
