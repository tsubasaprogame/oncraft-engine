package org.oncraft.ironyard.demo

import org.oncraft.render.api.RenderIronYardObject
import org.oncraft.render.api.RenderVector3

/** Чистая таблица цветов объектов IRON YARD (без состояния в рендере). */
object IronYardPalette {

    private val LIGHT_KEYS = listOf("led", "lamp", "signal", "tail", "head", "brake", "amber")

    fun colorForPart(car: IronYardCar, partKey: String): String {
        car.paintColor(partKey)?.let { return it }
        val k = partKey.lowercase()
        return when {
            k.startsWith("wheel") || k.contains("wheel") || k.contains("tire") || k.contains("rubber") -> "#15171a"
            k.contains("grille") || k.contains("mask") || k.contains("intake") ||
                k.contains("вентиляция") || k.contains("scoop") || k.contains("shell") ||
                k.contains("case") || k.contains("bezel") || k.contains("tape") -> "#1c1f22"
            k.contains("graphite") || k.contains("trim") || k.contains("spoiler") ||
                k.contains("wing") || k.contains("blade") || k.contains("bull") ||
                k.contains("bar") || k.contains("rails") || k.contains("skirt") ||
                k == "ram" || k.startsWith("ram_") || k.startsWith("ram ") ||
                k.contains("boost") -> "#2b2f33"
            k.contains("exhaust") || k.contains("alloy") || k.contains("chrome") ||
                k.startsWith("tip") || k.startsWith("pipe") || k.contains("bolt") ||
                k.contains("tow") || k.contains("guard") || k.contains("lip") ||
                k.contains("blower") || k.contains("throttle") || k.contains("butterfly") ||
                k.contains("pylon") || k.contains("endplate") -> "#9aa3ab"
            k.contains("brake") || k.contains("tail") || k.contains("red") -> "#e0203a"
            k.contains("amber") || k.contains("turn") -> "#ffb347"
            k.contains("signal") || k.contains("lamp") || k.contains("led") ||
                k.contains("light") || k.contains("diode") || k.contains("lens") -> "#ffc128"
            k.contains("ice") || k.contains("glass") -> "#bfe9ff"
            k.contains("badge") || k.contains("ivory") -> "#f3ead6"
            k.contains("bronze") -> "#8a6a3f"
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
            // Deep electric blue: pale cyan (#7fd4ff) at emissive=1.0 tone-mapped to
            // near-white against the sky; low red channel keeps the flame visibly blue.
            name.contains("N2O") -> "#146eff"
            name.contains("BrakeTrails") -> "#17191c"
            else -> "#2b2f33"
        }
    }
}