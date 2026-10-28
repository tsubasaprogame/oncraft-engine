package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.entity.model.SlotType
import org.oncraft.i18n.Messages
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketTab
import org.oncraft.ui.desktop.theme.CornerCutShape
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.ItemSlot
import org.oncraft.ui.desktop.theme.ItemTooltip
import org.oncraft.ui.desktop.theme.StatGroup
import org.oncraft.ui.desktop.theme.StatUi
import org.oncraft.ui.desktop.theme.appColors
import org.oncraft.ui.desktop.theme.appTypography
import org.oncraft.ui.desktop.theme.neonBorder
import org.oncraft.ui.desktop.theme.scanlines

/**
 * Разрешённая модель оффера, приходящая из MarketHost.
 *
 * Экран не трогает реестры и i18n: статы и описание резолвятся выше.
 * Это важно для hover — тултип не должен ходить в реестр на каждом
 * движении мыши.
 */
data class BuyOffer(
    val templateId: String,
    val displayName: String,
    val abbr: String,
    val kind: MarketKind,
    val unitPrice: Long,
    val stock: Int?,
    /** TD-22 Ф3a: товар закрыт правилом (тир, репутация). */
    val locked: Boolean = false,
    val lockedReason: String? = null,
    /** Тип слота — для процедурной голограммы. */
    val slotType: SlotType = SlotType.UTILITY,
    /** Тир модуля 1..3 — меняет геометрию голограммы и метку в тултипе. */
    val tier: Int = 1,
    /** Готовые статы для тултипа. */
    val stats: List<StatUi> = emptyList(),
    val description: String? = null,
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
    const val MODULES = "MODULES"
    const val GOODS = "GOODS"
    const val SELL = "SELL"
    const val EMPTY = "NO ITEMS AVAILABLE"
    const val SUBTITLE = "ORBITAL MARKET · SECTOR 7"
}

/**
 * Магазин на компонентах темы (дизайн-док §5, шаг 5).
 *
 * ## Сетка
 *
 * Колонки квантуются от ширины (4/5/6 в BuyColumn), а не `Adaptive`:
 * плавная сетка дёргается на каждом пикселе ресайза, и hover переезжает
 * на соседний слот. Ключ `templateId` обязателен — без него Compose
 * переиспользует ячейки при смене вкладки, и подсказка показывается
 * не для того предмета.
 *
 * ## Тултип
 *
 * Живёт в `Popup`, поэтому не участвует в раскладке: при появлении он
 * не сдвигает соседние ячейки и не перекрывает свой слот.
 */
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
    val colors = appColors

    var tabIdx by remember(market) { mutableIntStateOf(0) }
    var selectedId by remember(market, tabIdx) { mutableStateOf<String?>(null) }
    var hoveredOffer by remember(market, tabIdx) { mutableStateOf<BuyOffer?>(null) }
    val tab = market.tabs.getOrNull(tabIdx)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.void)
            // Один слой scanlines на весь экран: магазин читается как монитор,
            // а не как набор панелей с разной зернистостью.
            .scanlines(alpha = 0.08f)
            .padding(16.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            MarketHeader(facilityName, credits, onBack)
            Spacer(Modifier.height(14.dp))

            TabBar(market.tabs, messages, tabIdx) { tabIdx = it }
            Spacer(Modifier.height(14.dp))

            if (tab == null) {
                EmptyState(L.EMPTY)
                return@Column
            }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                BuyColumn(
                    offers = buyOffersByTab[tab.id].orEmpty(),
                    credits = credits,
                    selectedId = selectedId,
                    onSelect = { offer ->
                        selectedId = offer.templateId
                        onBuy(offer.templateId, 1)
                    },
                    onHover = { offer, inside ->
                        hoveredOffer = if (inside) offer else null
                    },
                    modifier = Modifier.weight(1.5f).fillMaxHeight().padding(end = 12.dp),
                )

                SellColumn(
                    sellables = sellables,
                    onSell = onSell,
                    modifier = if (sellables.isEmpty()) {
                        // Пустая колонка не должна съедать треть экрана —
                        // сетка получает ширину, когда продавать нечего.
                        Modifier.width(120.dp).fillMaxHeight().padding(start = 12.dp)
                    } else {
                        Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp)
                    },
                )
            }
        }

    }
}

@Composable
private fun MarketHeader(facilityName: String, credits: Long, onBack: () -> Unit) {
    val colors = appColors
    val typography = appTypography

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        SoundButton(onClick = onBack) { Text("◄ " + L.BACK) }
        Spacer(Modifier.width(16.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = facilityName.uppercase(),
                style = typography.screenTitle.copy(
                    fontSize = 26.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 3.sp,
                ),
                color = colors.neon,
            )
            Text(
                text = L.SUBTITLE,
                style = typography.caption.copy(letterSpacing = 2.sp),
                color = colors.textLo,
            )
        }

        Text(
            text = "${L.CREDITS}: $credits",
            style = typography.tabular.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
            color = colors.amber,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    val colors = appColors
    val typography = appTypography

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            style = typography.sectionTitle.copy(letterSpacing = 2.sp),
            color = colors.textMid,
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(colors.line),
        )
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun EmptyState(text: String) {
    val colors = appColors
    val typography = appTypography

    Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = typography.caption.copy(letterSpacing = 3.sp),
            color = colors.textLo,
        )
    }
}

@Composable
private fun BuyColumn(
    offers: List<BuyOffer>,
    credits: Long,
    selectedId: String?,
    onSelect: (BuyOffer) -> Unit,
    onHover: (BuyOffer, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // TD-22 Ф3a: HULL — тоже карточка. Без этой строки корпуса
    // отфильтровывались в никуда, и вкладка показывала «Nothing here».
    val goods = offers.filter { it.kind == MarketKind.MODULE || it.kind == MarketKind.HULL }
    val items = offers.filter { it.kind == MarketKind.ITEM }

    Column(modifier) {
        if (goods.isEmpty() && items.isEmpty()) {
            EmptyState(L.EMPTY)
            return@Column
        }

        if (goods.isNotEmpty()) {
            SectionLabel(L.MODULES)
            LazyVerticalGrid(
                // Квантование: фиксированное число колонок. Плавный Adaptive
                // дёргает сетку при ресайзе, и hover переезжает на соседний слот.
                columns = GridCells.Fixed(6),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(goods, key = { it.templateId }) { offer ->
                    ItemSlot(
                        semanticKey = offer.templateId,
                        icon = { hovered ->
                            HologramIcon(
                                type = offer.slotType,
                                hovered = hovered,
                                iconSize = 96.dp,
                                tier = offer.tier,
                                // Заливка включена: замер показал +0.3% вызовов
                                // на сетку (HOLOGRAM-FACES-RESEARCH §8a).
                                withFaces = true,
                            )
                        },
                        label = offer.abbr.ifBlank { offer.displayName },
                        price = offer.unitPrice,
                        disabled = offer.unitPrice > credits,
                        locked = offer.locked,
                        selected = selectedId == offer.templateId,
                        onClick = { onSelect(offer) },
                        onHoverChange = { inside -> onHover(offer, inside) },
                        size = 120.dp,
                        tooltip = {
                            // Тултип живёт ВНУТРИ слота: тогда Popup берёт
                            // anchorBounds самой ячейки и выезжает рядом с ней.
                            // Из корня экрана он якорился к (0,0).
                            ItemTooltip(
                                title = offer.displayName,
                                subtitle = tierLabel(offer.kind, offer.tier),
                                description = offer.description,
                                groups = listOf(StatGroup(stats = offer.stats)),
                                anchor = DpOffset(0.dp, 0.dp),
                                warning = offer.lockedReason,
                            )
                        },
                    )
                }
            }
        }

        if (items.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SectionLabel(L.GOODS)
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(items, key = { it.templateId }) { offer ->
                    GoodsRow(offer, credits) { onSelect(offer) }
                }
            }
        }
    }
}

@Composable
private fun GoodsRow(offer: BuyOffer, credits: Long, onClick: () -> Unit) {
    val colors = appColors
    val typography = appTypography
    val shape = remember { CornerCutShape(6.dp) }
    val unaffordable = offer.unitPrice > credits

    Row(
        Modifier
            .fillMaxWidth()
            .neonBorder(shape = shape, color = colors.line, width = 1.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = offer.displayName,
            style = typography.statValue,
            color = if (unaffordable) colors.danger else colors.textHi,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = offer.unitPrice.toString(),
            style = typography.tabular,
            color = if (unaffordable) colors.danger else colors.amber,
        )
        Spacer(Modifier.width(10.dp))
        SoundButton(onClick = onClick) { Text("BUY") }
    }
}

@Composable
private fun SellColumn(
    sellables: List<SellableEntry>,
    onSell: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        SectionLabel(L.SELL)
        if (sellables.isEmpty()) {
            EmptyState(L.EMPTY)
        } else {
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

@Composable
private fun SellRow(entry: SellableEntry, onSell: (String, Int) -> Unit) {
    val colors = appColors
    val typography = appTypography
    val shape = remember { CornerCutShape(6.dp) }

    Row(
        Modifier
            .fillMaxWidth()
            .neonBorder(shape = shape, color = colors.line, width = 1.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.displayName,
            style = typography.statValue,
            color = colors.textHi,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "×${entry.qty}  ${entry.unitPrice}",
            style = typography.tabular,
            color = colors.amber,
        )
        Spacer(Modifier.width(10.dp))
        SoundButton(onClick = { onSell(entry.instanceId, 1) }) { Text("SELL") }
    }
}

/**
 * Тип предмета для подзаголовка тултипа: имя enum в верхнем регистре.
 *
 * Раньше здесь был литеральный русский текст — при переключении на EN
 * игрок видел бы «модуль» латиницей рядом.
 */
private fun kindLabel(kind: MarketKind): String = kind.name

/**
 * Подзаголовок тултипа: тип + тир («MODULE · TIER 2»).
 *
 * Тир виден и в геометрии голограммы (два ствола против одного), но
 * цифрой его подтвердить надёжнее: силуэт читается не мгновенно.
 */
private fun tierLabel(kind: MarketKind, tier: Int): String =
    if (tier > 1) "${kind.name} · TIER $tier" else kind.name

@Composable
private fun TabBar(tabs: List<MarketTab>, messages: Messages, active: Int, onSelect: (Int) -> Unit) {
    val colors = appColors
    val typography = appTypography
    val shape = remember { CornerCutShape(6.dp) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEachIndexed { idx, tab ->
            val isActive = idx == active
            Box(
                Modifier
                    .neonBorder(
                        shape = shape,
                        color = if (isActive) colors.neon else colors.line,
                        width = if (isActive) 2.dp else 1.dp,
                        glow = if (isActive) 6.dp else 0.dp,
                    )
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = messages.get(tab.labelKey).uppercase(),
                    style = typography.caption.copy(letterSpacing = 1.5.sp),
                    color = if (isActive) colors.neon else colors.textMid,
                )
            }
        }
    }
}
