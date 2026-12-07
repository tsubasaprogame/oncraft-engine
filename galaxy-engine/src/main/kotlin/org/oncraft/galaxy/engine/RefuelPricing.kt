package org.oncraft.galaxy.engine

/**
 * Цена дозаправки в порту (SPACEPORT). Полный бак из 20 единиц стоит 180 кредитов,
 * как в макете B8.
 */
object RefuelPricing {
    const val PRICE_PER_UNIT: Long = 9L

    fun costOf(missingUnits: Int): Long = missingUnits.coerceAtLeast(0).toLong() * PRICE_PER_UNIT
}
