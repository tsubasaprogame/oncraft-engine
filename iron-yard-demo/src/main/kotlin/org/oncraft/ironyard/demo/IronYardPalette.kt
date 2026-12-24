package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardObject
import org.oncraft.render.api.RenderVector3

/** Чистая таблица цветов объектов IRON YARD (без состояния в рендере). */
object IronYardPalette {

    private val LIGHT_KEYS = listOf("led", "lamp", "signal", "tail", "head", "brake", "amber")

    fun colorForPart(car: IronYardCar, partKey: String): String {
        car.paintColor(partKey)?.let { return it }
        return when {
            partKey.startsWith("wheel") || partKey.contains("tire") -> "#15171a"
            partKey.contains("grille") || partKey.contains("mask") || partKey.contains("intake") -> "#1c1f22"
            partKey.contains("exhaust") || partKey.startsWith("tip") || partKey.contains("alloy") -> "#9aa3ab"
            partKey.contains("brake") || partKey.contains("tail") -> "#e0203a"
            partKey.contains("amber") || partKey.contains("turn") -> "#ffb347"
            partKey.contains("signal") || partKey.contains("lamp") -> "#ffc128"
            partKey.contains("ice") || partKey.contains("glass") -> "#bfe9ff"
            partKey.contains("led") -> "#e0203a"
            partKey.contains("badge") || partKey.contains("trim") || partKey.contains("ivory") -> "#f3ead6"
            partKey.contains("bronze") -> "#8a6a3f"
            else -> "#2b2f33"
        }
    }

    fun emissiveForPart(car: IronYardCar, partKey: String): Double {
        if (LIGHT_KEYS.any { partKey.contains(it) }) return 1.0
        if (car.boost && (partKey.contains("exhaust") || partKey.startsWith("tip"))) return 0.8
        return 0.0
    }

    fun colorForProp(name: String): String {
        return when {
            name.contains("Rubber") || name.contains("Tire") -> "#15171a"
            name.contains("Paper") || name.contains("Ivory") -> "#f3ead6"
            name.contains("Scrap") || name.contains("Alloy") -> "#9aa3ab"
            name.contains("Cans") || name.contains("Bronze") -> "#8a6a3f"
            name.contains("Bricks") || name.contains("Rubble") -> "#c43421"
            name.contains("Graphite") || name.contains("Concrete") -> "#2b2f33"
            else -> "#626f46"
        }
    }

    fun colorForFx(name: String): String {
        return when {
            name.startsWith("FX Fire") -> "#ff7a1f"
            name.startsWith("FX Smoke") -> "#6b6b6b"
            name.startsWith("FX Scorch") -> "#1b1a18"
            name.startsWith("FX Oil") -> "#17191c"
            name.contains("Shards") -> "#9aa3ab"
            name.contains("Sparks") -> "#ffc329"
            name.contains("N2O") -> "#7fd4ff"
            name.contains("BrakeTrails") -> "#17191c"
            else -> "#2b2f33"
        }
    }
}