package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.i18n.Messages
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketTab

// TODO PNG icons: abbr fields on BuyOffer/SellableEntry are text placeholders
// for future module/goods sprites. When PNGs land, add imagePath: String?
// and swap Text(abbr) for Image(painterResource(...)) inside ModuleCard and
// SellRow. Do not add the field now.

/**
 * Resolved view-model passed from Main.kt.
 * The screen does not touch TemplateRegistry or i18n directly.
 */
data class BuyOffer(
    val templateId: String,
    val displayName: String,
    val abbr: String,
    val kind: MarketKind,
    val unitPrice: Long,
    val stock: Int?,
    /**
     * TD-22 Ф3a: товар закрыт по тиру корабля.
     *
     * Причина блокировки берётся из домена (`MarketAccess`), экран её
     * только показывает — не выводит сам.
     */
    val locked: Boolean = false,
    /** Человекочитаемая причина блокировки или `null`. */
    val lockedReason: String? = null,
)

data class SellableEntry(
    val instanceId: String,
    val displayName: String,
    val abbr: String,
    val qty: Int,
    val unitPrice: Long,
)

// TODO i18n: replace literals with tr() keys when helper is confirmed.
private object L {
    const val BACK = "Back"
    const val CREDITS = "Credits"
    const val MODULES = "Modules"
    const val GOODS = "Goods"
    const val SELL = "Sell"
    const val BUY = "Buy"
    const val STOCK = "Stock"
    const val EMPTY = "Nothing here."
}

@Composable
fun MarketScreen(
    facilityName: String,
    messages: Messages,
    market: Market,
    credits: Long,
    buyOffersByTab: Map<String, List<BuyOffer>>,
    sellables: List<SellableEntry>,
    onBuy: (templateId: String, qty: Int) -> Unit,
    onSell: (instanceId: String, qty: Int) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tabIdx by remember(market) { mutableIntStateOf(0) }
    val tab = market.tabs.getOrNull(tabIdx)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1220))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SoundButton(onClick = onBack) { Text(L.BACK) }
            Spacer(Modifier.width(16.dp))
            Text(
                facilityName,
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${L.CREDITS}: $credits",
                color = Color(0xFFF0C674),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(12.dp))

        if (tab == null) {
            Text(L.EMPTY, color = Color.Gray)
            return@Column
        }

        TabBar(market.tabs, messages, tabIdx) { tabIdx = it }
        Spacer(Modifier.height(12.dp))

        Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .weight(1.4f)
                    .fillMaxHeight()
                    .padding(end = 12.dp),
            ) {
                val offers = buyOffersByTab[tab.id].orEmpty()
                // TD-22 Ф3a: HULL — тоже карточка, но не модуль. Без этой строки
                // корпуса отфильтровывались в никуда и вкладка показывала
                // «Nothing here», хотя офферы в контенте есть.
                val modules = offers.filter {
                    it.kind == MarketKind.MODULE || it.kind == MarketKind.HULL
                }
                val items = offers.filter { it.kind == MarketKind.ITEM }

                if (modules.isNotEmpty()) {
                    SectionHeader(L.MODULES)
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 130.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f, fill = items.isEmpty()),
                    ) {
                        items(modules, key = { it.templateId }) { offer ->
                            ModuleCard(offer, credits, onBuy)
                        }
                    }
                }

                if (items.isNotEmpty()) {
                    SectionHeader(L.GOODS)
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    ) {
                        items(items, key = { it.templateId }) { offer ->
                            ItemRow(offer, credits, onBuy)
                        }
                    }
                }

                if (modules.isEmpty() && items.isEmpty()) {
                    Text(L.EMPTY, color = Color.Gray)
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = 12.dp),
            ) {
                SectionHeader(L.SELL)
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(sellables, key = { it.instanceId }) { entry ->
                        SellRow(entry, onSell)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        color = Color(0xFF89B4FA),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun TabBar(tabs: List<MarketTab>, messages: Messages, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEachIndexed { i, t ->
            val active = i == selected
            SoundButton(onClick = { onSelect(i) }) {
                Text(
                    messages.get(t.labelKey),
                    color = if (active) Color.White else Color.Gray,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun ModuleCard(
    offer: BuyOffer,
    credits: Long,
    onBuy: (String, Int) -> Unit,
) {
    val maxAffordable = (credits / offer.unitPrice).toInt().coerceAtLeast(0)
    val maxQty = offer.stock?.let { minOf(it, maxAffordable) } ?: maxAffordable
    var qty by remember(offer.templateId) { mutableIntStateOf(1) }
    val effectiveQty = qty.coerceIn(1, maxQty.coerceAtLeast(1))
    val canBuy = maxQty >= 1 && !offer.locked

    Column(
        Modifier
            .background(Color(0xFF16202F), RoundedCornerShape(8.dp))
            .padding(10.dp),
    ) {
        // PNG placeholder: swap to Image(painterResource(offer.imagePath)) later.
        Text(
            offer.abbr,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(offer.displayName, color = Color(0xFFCDD6F4), fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Text("${offer.unitPrice}", color = Color(0xFFF0C674), fontSize = 13.sp)
        if (offer.stock != null) {
            Text("${L.STOCK}: ${offer.stock}", color = Color.Gray, fontSize = 11.sp)
        }
        // TD-22 Ф3a: причина берётся из домена, экран её только показывает.
        if (offer.locked) {
            Text(
                text = "🔒 ${offer.lockedReason ?: ""}",
                color = Color(0xFFE06C75),
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        QtyStepper(
            qty = effectiveQty,
            onDelta = { d -> qty = (effectiveQty + d).coerceIn(1, maxQty.coerceAtLeast(1)) },
            enabled = canBuy,
        )
        Spacer(Modifier.height(6.dp))
        SoundButton(
            onClick = { if (canBuy) onBuy(offer.templateId, effectiveQty) },
        ) { Text(L.BUY) }
    }
}

@Composable
private fun ItemRow(
    offer: BuyOffer,
    credits: Long,
    onBuy: (String, Int) -> Unit,
) {
    val maxAffordable = (credits / offer.unitPrice).toInt().coerceAtLeast(0)
    val maxQty = offer.stock?.let { minOf(it, maxAffordable) } ?: maxAffordable
    var qty by remember(offer.templateId) { mutableIntStateOf(1) }
    val effectiveQty = qty.coerceIn(1, maxQty.coerceAtLeast(1))
    val canBuy = maxQty >= 1 && !offer.locked

    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF16202F), RoundedCornerShape(6.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(offer.displayName, color = Color(0xFFCDD6F4), fontSize = 13.sp)
            val stockText = offer.stock?.let { " | ${L.STOCK}: $it" } ?: ""
            Text("${offer.unitPrice}$stockText", color = Color(0xFFF0C674), fontSize = 11.sp)
        }
        QtyStepper(
            qty = effectiveQty,
            onDelta = { d -> qty = (effectiveQty + d).coerceIn(1, maxQty.coerceAtLeast(1)) },
            enabled = canBuy,
        )
        Spacer(Modifier.width(8.dp))
        SoundButton(
            onClick = { if (canBuy) onBuy(offer.templateId, effectiveQty) },
        ) { Text(L.BUY) }
    }
}

@Composable
private fun SellRow(entry: SellableEntry, onSell: (String, Int) -> Unit) {
    var qty by remember(entry.instanceId) { mutableIntStateOf(1) }
    val effectiveQty = qty.coerceIn(1, entry.qty.coerceAtLeast(1))
    val canSell = entry.qty >= 1

    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF1A2A1A), RoundedCornerShape(6.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.displayName, color = Color(0xFFCDD6F4), fontSize = 13.sp)
            Text(
                "${entry.unitPrice} x${entry.qty}",
                color = Color(0xFFF0C674),
                fontSize = 11.sp,
            )
        }
        QtyStepper(
            qty = effectiveQty,
            onDelta = { d -> qty = (effectiveQty + d).coerceIn(1, entry.qty.coerceAtLeast(1)) },
            enabled = canSell,
        )
        Spacer(Modifier.width(8.dp))
        SoundButton(
            onClick = { if (canSell) onSell(entry.instanceId, effectiveQty) },
        ) { Text(L.SELL) }
    }
}

@Composable
private fun QtyStepper(
    qty: Int,
    onDelta: (Int) -> Unit,
    enabled: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SoundButton(onClick = { if (enabled) onDelta(-1) }) { Text("-") }
        Text(
            qty.toString(),
            color = Color.White,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        SoundButton(onClick = { if (enabled) onDelta(+1) }) { Text("+") }
    }
}
