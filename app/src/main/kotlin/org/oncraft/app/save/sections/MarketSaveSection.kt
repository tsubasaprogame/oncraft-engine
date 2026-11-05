package org.oncraft.app.save.sections

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.app.slices.session.MarketStockSnapshot
import org.oncraft.save.model.SaveSection

class MarketSaveSection(
    private val markets: MarketSlices,
) : SaveSection {
    override val sectionId: String = "market"
    override val sectionVersion: Int = 1
    override fun serialize(): Any = markets.stockSnapshot()
}

object MarketStockSaveCodec {
    fun decode(node: JsonNode, mapper: ObjectMapper): MarketStockSnapshot {
        require(node.isObject) { "Market section must be an object" }
        node.fields().forEach { (facilityId, facilityNode) ->
            require(facilityNode.isObject) { "Market facility '$facilityId' must be an object" }
            facilityNode.fields().forEach { (templateId, stockNode) ->
                require(stockNode.isIntegralNumber && stockNode.canConvertToInt()) {
                    "Market stock '$facilityId/$templateId' must be an Int JSON number"
                }
                require(stockNode.intValue() >= 0) {
                    "Market stock '$facilityId/$templateId' must be nonnegative"
                }
            }
        }

        val snapshot = linkedMapOf<String, Map<String, Int>>()
        node.fields().forEach { (facilityId, facilityNode) ->
            val stocks = linkedMapOf<String, Int>()
            facilityNode.fields().forEach { (templateId, stockNode) ->
                stocks[templateId] = stockNode.intValue()
            }
            snapshot[facilityId] = stocks
        }
        return snapshot
    }
}
