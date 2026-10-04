package org.oncraft.ui.desktop

/**
 * Short label for a module template, matching ShipScreen's hex labels.
 * These labels are placeholders until PNG icons are wired up (TD-22 visual).
 * Kept in one place so ShipScreen and MarketScreen cannot drift.
 */
fun moduleAbbr(templateId: String): String = when {
    templateId.startsWith("shield_special") -> "ABL"
    templateId.startsWith("shield")         -> "SHD"
    templateId.startsWith("laser")          -> "LAS"
    templateId.startsWith("missile")        -> "MSL"
    templateId.startsWith("engine")         -> "ENG"
    templateId.startsWith("fuel")           -> "FUEL"
    templateId.startsWith("hull")           -> "HUL"
    templateId.startsWith("scanner")        -> "SCN"
    templateId.startsWith("locator")        -> "LOC"
    templateId.startsWith("repair")         -> "DRN"
    templateId.startsWith("cargo")          -> "GRB"
    else                                    -> templateId.take(3).uppercase()
}

/** Returns "" | "1" | "2" | "3" from the _mkN suffix. */
fun moduleTier(templateId: String): String {
    val i = templateId.lastIndexOf("_mk")
    if (i < 0) return ""
    return templateId.substring(i + 3).take(1)
}
