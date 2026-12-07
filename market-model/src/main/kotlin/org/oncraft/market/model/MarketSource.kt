package org.oncraft.market.model

interface MarketSource {
    fun load(): List<Market>
}