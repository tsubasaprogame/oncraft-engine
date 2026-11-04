# Finite Market Stock Trading Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Реализовать конечные рыночные остатки с сохранением в save v1, продажу через render bridge и проверяемый цикл покупки/продажи в headless-боте.

**Architecture:** `MarketSlices` остаётся единственным владельцем неизменяемого снимка рынков и сериализует сделки через существующий mutex. Чистый `MarketEngine` проверяет остаток, save-адаптер хранит только числовые значения, а версионированный render contract получает аддитивные поля и команду продажи.

**Tech Stack:** Kotlin, coroutines Mutex, Jackson, JUnit 5/kotlin.test, Gradle, существующий loopback TCP render bridge.

## Global Constraints

- `SaveFormat.CURRENT_VERSION = 1`; production `SaveMigrator` остаётся с пустым списком миграций.
- `RENDER_SCHEMA_VERSION = 1`; новые JSON-поля имеют безопасные defaults.
- `stock: null` означает бесконечный запас; число должно быть неотрицательным.
- Не добавлять restock, динамические цены, market capacity и multiplayer-синхронизацию.
- Не менять обычные файлы в `saves/`; демо использует изолированную директорию.
- Не запускать видимый renderer/GLFW/OpenGL и native audio smoke.
- Gradle запускается с JDK 21:

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
```

---

## File Structure

- `market-engine/.../MarketEngine.kt`: чистая проверка доступного остатка.
- `market-engine/.../BuyResult.kt`: явный отказ `NotEnoughStock`.
- `slices-session/.../MarketSlices.kt`: сделки, snapshot и восстановление остатков.
- `app/.../MarketSaveSection.kt`: сериализация и Jackson-декодирование секции `market`.
- `app/Main.kt`, `ui-desktop/Main.kt`: регистрация и восстановление секции.
- `render-api/.../RenderContract.kt`: команда продажи и рыночная проекция.
- `render-bridge/.../CommandGate.kt`: валидация, маршрутизация и дедупликация.
- `render-bridge/.../InteractionBoundary.kt`: вызов продажи и проекция рынка.
- `content/markets/earth_market.json`: стартовые конечные остатки.
- `demo-bot/.../DemoScenario.kt`: доказательный цикл покупки и продажи.
- Тесты рядом с каждым компонентом; документация обновляется после зелёных проверок.

### Task 1: Ограничение покупки конечным остатком

**Files:**
- Modify: `market-engine/src/main/kotlin/org/oncraft/market/engine/BuyResult.kt`
- Modify: `market-engine/src/main/kotlin/org/oncraft/market/engine/MarketEngine.kt:56-60`
- Create: `market-engine/src/test/kotlin/org/oncraft/market/engine/MarketStockTest.kt`

**Interfaces:**
- Consumes: существующий `MarketEngine.buy(state, market, templateId, qty, playerTier)`.
- Produces: `BuyResult.NotEnoughStock`; успешная покупка не меняет `Market`, изменение остатка выполняет Task 2.

- [ ] **Step 1: Написать падающие тесты**

Создать `MarketStockTest.kt`:

```kotlin
package org.oncraft.market.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketStockTest {
    private val player = PlayerState.Active(
        playerId = "p",
        credits = 1_000,
        ships = listOf(ShipInstance(id = "s", templateId = "scout", name = "S", hullId = "hull_mk1")),
        activeShipId = "s",
    )

    private fun market(stock: Int?) = Market(
        facilityId = "market",
        tabs = listOf(
            MarketTab(
                id = "modules",
                labelKey = "modules",
                offers = listOf(MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = stock)),
            ),
        ),
    )

    @Test
    fun `finite stock permits exact remaining quantity`() {
        val result = MarketEngine.buy(player, market(stock = 2), "laser_mk1", 2, "mk1")

        assertIs<BuyResult.Success>(result)
        assertEquals(800, result.newState.credits)
        assertEquals(2, result.newState.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `quantity above finite stock is rejected without player mutation`() {
        val result = MarketEngine.buy(player, market(stock = 1), "laser_mk1", 2, "mk1")

        assertEquals(BuyResult.NotEnoughStock, result)
        assertEquals(1_000, player.credits)
        assertEquals(0, player.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `zero finite stock rejects purchase`() {
        assertEquals(
            BuyResult.NotEnoughStock,
            MarketEngine.buy(player, market(stock = 0), "laser_mk1", 1, "mk1"),
        )
    }

    @Test
    fun `null stock remains unlimited`() {
        assertIs<BuyResult.Success>(
            MarketEngine.buy(player, market(stock = null), "laser_mk1", 20, "mk1"),
        )
    }
}
```

- [ ] **Step 2: Убедиться, что тест падает по отсутствию контракта**

Run: `./gradlew.bat :market-engine:test --tests "org.oncraft.market.engine.MarketStockTest" --console=plain`

Expected: compilation FAIL, `BuyResult.NotEnoughStock` unresolved.

- [ ] **Step 3: Добавить минимальную реализацию**

В `BuyResult` добавить:

```kotlin
data object NotEnoughStock : BuyResult
```

В `MarketEngine.buy` сразу после существующего `when (MarketAccess.blockReason(...))` и до вычисления `total` добавить:

```kotlin
if (offer.stock != null && qty > offer.stock) return BuyResult.NotEnoughStock
```

Существующие проверки `qty <= 0`, `NoShip`, допуска и кредитов не перемещать.

- [ ] **Step 4: Запустить модульные тесты**

Run: `./gradlew.bat :market-engine:test --console=plain`

Expected: `BUILD SUCCESSFUL`, все старые и новые тесты PASS.

- [ ] **Step 5: Commit**

```bash
git add market-engine/src/main/kotlin/org/oncraft/market/engine/BuyResult.kt market-engine/src/main/kotlin/org/oncraft/market/engine/MarketEngine.kt market-engine/src/test/kotlin/org/oncraft/market/engine/MarketStockTest.kt
git commit -m "feat: enforce finite market stock"
```

### Task 2: Атомарное изменение склада и save-snapshot в MarketSlices

**Files:**
- Modify: `slices-session/src/main/kotlin/org/oncraft/app/slices/session/MarketSlices.kt`
- Create: `slices-session/src/test/kotlin/org/oncraft/app/slices/session/MarketSlicesStockTest.kt`

**Interfaces:**
- Consumes: `BuyResult.NotEnoughStock`, существующие `BuyResult.Success` и `SellResult.Success`.
- Produces:

```kotlin
typealias MarketStockSnapshot = Map<String, Map<String, Int>>
fun MarketSlices.stockSnapshot(): MarketStockSnapshot
suspend fun MarketSlices.restoreStock(snapshot: MarketStockSnapshot)
```

- [ ] **Step 1: Написать падающие тесты сделок и восстановления**

Создать тест с локальной фикстурой:

```kotlin
package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.core.errors.Result
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.engine.SellResult
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class MarketSlicesStockTest {
    @Test
    fun `buy decrements and sell restores finite stock while null stays infinite`() = runBlocking {
        val fixture = fixture()

        assertIs<BuyResult.Success>(fixture.slices.buy("market", "laser_mk1", 1))
        assertEquals(1, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertIs<BuyResult.Success>(fixture.slices.buy("market", "food", 2))
        assertEquals(null, fixture.slices.market("market")?.tabs?.single()?.offers?.get(1)?.stock)

        val itemId = fixture.player().inventory.all().single { it.templateId == "laser_mk1" }.id
        assertIs<SellResult.Success>(fixture.slices.sell("market", itemId, 1))
        assertEquals(2, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertEquals(130, fixture.player().credits)
    }

    @Test
    fun `rejected purchase leaves stock and credits unchanged`() = runBlocking {
        val fixture = fixture()

        assertEquals(BuyResult.NotEnoughStock, fixture.slices.buy("market", "laser_mk1", 3))

        assertEquals(2, fixture.slices.market("market")?.tabs?.single()?.offers?.get(0)?.stock)
        assertEquals(200, fixture.player().credits)
    }

    @Test
    fun `stock snapshot restores zero ignores unknown entries and validates atomically`() = runBlocking {
        val fixture = fixture()
        fixture.slices.restoreStock(
            mapOf(
                "market" to mapOf("laser_mk1" to 0),
                "unknown" to mapOf("missing" to 4),
            ),
        )

        assertEquals(
            mapOf("market" to mapOf("laser_mk1" to 0)),
            fixture.slices.stockSnapshot(),
        )
        val before = fixture.slices.stockSnapshot()
        assertFailsWith<IllegalArgumentException> {
            fixture.slices.restoreStock(mapOf("market" to mapOf("laser_mk1" to -1)))
        }
        assertEquals(before, fixture.slices.stockSnapshot())
    }

    private class Fixture(val slices: MarketSlices, private val engine: PlayerEngine) {
        suspend fun player() = engine.current().getOrThrow() as PlayerState.Active
    }

    private fun fixture(): Fixture {
        val player = PlayerEngine(
            "p",
            PlayerState.Active(
                playerId = "p",
                credits = 200,
                ships = listOf(ShipInstance(id = "s", templateId = "scout", name = "S", hullId = "hull_mk1")),
                activeShipId = "s",
            ),
        )
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(
                    id = "all",
                    labelKey = "all",
                    offers = listOf(
                        MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = 2),
                        MarketOffer(MarketKind.ITEM, "food", 10, stock = null),
                    ),
                ),
            ),
        )
        return Fixture(MarketSlices(mapOf("market" to market), MarketEngine, player), player)
    }
}
```

- [ ] **Step 2: Убедиться, что тест падает**

Run: `./gradlew.bat :slices-session:test --tests "org.oncraft.app.slices.session.MarketSlicesStockTest" --console=plain`

Expected: compilation FAIL, `stockSnapshot` and `restoreStock` unresolved; первый тест также выявит отсутствие изменения остатка.

- [ ] **Step 3: Реализовать владение неизменяемым снимком**

В `MarketSlices.kt` объявить:

```kotlin
typealias MarketStockSnapshot = Map<String, Map<String, Int>>

@Volatile
private var markets: Map<String, Market> = markets
```

Конструктор принимает обычный параметр `markets: Map<String, Market>` вместо `private val markets`; его имя сохраняется для совместимости существующих named-вызовов. Все операции `buy`, `sell`, `market` продолжают выполняться под `mutex.withLock`.

Добавить детерминированный snapshot:

```kotlin
fun stockSnapshot(): MarketStockSnapshot {
    val snapshot = markets
    return snapshot.toSortedMap().mapNotNull { (facilityId, market) ->
        val stocks = market.tabs.flatMap { it.offers }
            .filter { it.stock != null }
            .sortedBy { it.templateId }
            .associate { it.templateId to it.stock!! }
        if (stocks.isEmpty()) null else facilityId to stocks
    }.toMap()
}
```

Добавить целиком валидируемое восстановление:

```kotlin
suspend fun restoreStock(snapshot: MarketStockSnapshot) = mutex.withLock {
    snapshot.forEach { (facilityId, stocks) ->
        stocks.forEach { (templateId, stock) ->
            require(stock >= 0) { "Negative market stock: $facilityId/$templateId=$stock" }
        }
    }
    markets = markets.mapValues { (facilityId, market) ->
        val saved = snapshot[facilityId].orEmpty()
        market.copy(
            tabs = market.tabs.map { tab ->
                tab.copy(
                    offers = tab.offers.map { offer ->
                        if (offer.stock == null) offer
                        else offer.copy(stock = saved[offer.templateId] ?: offer.stock)
                    },
                )
            },
        )
    }
}
```

Добавить приватную функцию, которая сначала вычисляет новый рынок, не изменяя текущий:

```kotlin
private fun Map<String, Market>.withStockDelta(
    facilityId: String,
    templateId: String,
    delta: Int,
): Map<String, Market> {
    val market = getValue(facilityId)
    val updated = market.copy(
        tabs = market.tabs.map { tab ->
            tab.copy(
                offers = tab.offers.map { offer ->
                    if (offer.templateId != templateId || offer.stock == null) offer
                    else offer.copy(stock = Math.addExact(offer.stock!!, delta))
                },
            )
        },
    )
    return this + (facilityId to updated)
}
```

В `buy` после `Success` и до `playerEngine.restore` вычислить `val updated = markets.withStockDelta(facilityId, templateId, -qty)`, затем восстановить игрока, присвоить `markets = updated` и опубликовать событие. В `sell` использовать `+result.qty`. Это сохраняет отсутствие частичного применения при ошибке вычисления склада.

- [ ] **Step 4: Запустить тесты сессии**

Run: `./gradlew.bat :slices-session:test --console=plain`

Expected: `BUILD SUCCESSFUL`; существующий `MarketSlicesTradeEventTest` подтверждает по одному событию на сделку.

- [ ] **Step 5: Commit**

```bash
git add slices-session/src/main/kotlin/org/oncraft/app/slices/session/MarketSlices.kt slices-session/src/test/kotlin/org/oncraft/app/slices/session/MarketSlicesStockTest.kt
git commit -m "feat: persist market stock changes in session"
```

### Task 3: Секция market в save v1

**Files:**
- Create: `app/src/main/kotlin/org/oncraft/app/save/sections/MarketSaveSection.kt`
- Create: `app/src/test/kotlin/org/oncraft/app/save/sections/MarketSaveSectionTest.kt`
- Modify: `app/src/main/kotlin/org/oncraft/app/Main.kt:58-64`
- Modify: `ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt:140-150,158-243`

**Interfaces:**
- Consumes: `MarketSlices.stockSnapshot()` и `MarketSlices.restoreStock(...)`.
- Produces:

```kotlin
class MarketSaveSection(private val markets: MarketSlices) : SaveSection
object MarketStockSaveCodec {
    fun decode(node: JsonNode, mapper: ObjectMapper): MarketStockSnapshot
}
```

- [ ] **Step 1: Написать падающий round-trip тест**

Создать тест с реальным `MarketSlices`, `SaveRegistry` и `GameSaveService`:

```kotlin
package org.oncraft.app.save.sections

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import kotlinx.coroutines.runBlocking
import org.oncraft.app.slices.session.MarketSlices
import org.oncraft.core.errors.Result
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveFormat
import org.oncraft.save.model.SaveMigrator
import org.oncraft.save.model.SaveRegistry
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketSaveSectionTest {
    @Test
    fun `market section round trip preserves finite stock in save v1`(@TempDir dir: Path) = runBlocking {
        val source = slices()
        val registry = SaveRegistry().apply { register(MarketSaveSection(source)) }
        val service = GameSaveService(
            dir,
            registry,
            migrator = SaveMigrator(emptyList(), SaveFormat.CURRENT_VERSION),
        )

        assertIs<Result.Success<*>>(service.save("slot"))
        val save = service.load("slot").getOrThrow()
        assertEquals(1, save.formatVersion)
        assertEquals(1, save.sections["market"]?.get("market")?.get("laser_mk1")?.asInt())

        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val restored = slices()
        restored.restoreStock(MarketStockSaveCodec.decode(save.sections.getValue("market"), mapper))
        assertEquals(mapOf("market" to mapOf("laser_mk1" to 1)), restored.stockSnapshot())
    }

    @Test
    fun `save v1 without market section remains valid`(@TempDir dir: Path) {
        java.nio.file.Files.writeString(
            dir.resolve("legacy.json"),
            """{"formatVersion":1,"savedAt":"2026-11-04T00:00:00Z","playerName":"Ranger","sections":{"player":{}}}""",
        )
        val service = GameSaveService(dir, SaveRegistry())

        val save = service.load("legacy").getOrThrow()

        assertEquals(1, save.formatVersion)
        assertEquals(null, save.sections["market"])
    }

    @Test
    fun `non numeric market stock is rejected`() {
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val node = mapper.readTree("""{"market":{"laser_mk1":"broken"}}""")

        kotlin.test.assertFailsWith<IllegalArgumentException> {
            MarketStockSaveCodec.decode(node, mapper)
        }
    }

    private fun slices(): MarketSlices {
        val player = PlayerEngine("p", PlayerState.Active(playerId = "p"))
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(
                    id = "all",
                    labelKey = "all",
                    offers = listOf(
                        MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = 1),
                        MarketOffer(MarketKind.ITEM, "food", 10, stock = null),
                    ),
                ),
            ),
        )
        return MarketSlices(mapOf("market" to market), MarketEngine, player)
    }
}
```

- [ ] **Step 2: Убедиться, что тест падает**

Run: `./gradlew.bat :app:test --tests "org.oncraft.app.save.sections.MarketSaveSectionTest" --console=plain`

Expected: compilation FAIL, `MarketSaveSection` and `MarketStockSaveCodec` unresolved.

- [ ] **Step 3: Реализовать адаптер и подключить загрузку**

Создать `MarketSaveSection.kt`:

```kotlin
package org.oncraft.app.save.sections

import com.fasterxml.jackson.core.type.TypeReference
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
    private val type = object : TypeReference<MarketStockSnapshot>() {}

    fun decode(node: JsonNode, mapper: ObjectMapper): MarketStockSnapshot =
        mapper.convertValue(node, type)
}
```

В `app/Main.kt` зарегистрировать `MarketSaveSection(root.session.marketSlices)`.

В `ui-desktop/Main.kt` добавить ту же регистрацию и после восстановления player/galaxy, до итогового лога:

```kotlin
sections["market"]?.takeIf { !it.isNull }?.let { node ->
    runCatching {
        val stocks = MarketStockSaveCodec.decode(node, sectionMapper)
        kotlinx.coroutines.runBlocking {
            root.session.marketSlices.restoreStock(stocks)
        }
        restored += "market"
    }.onFailure {
        System.err.println("[UI-Desktop] market restore failed: ${it.message}")
    }
}
```

Импортировать `MarketSaveSection` и `MarketStockSaveCodec`; список миграций и `SaveFormat.CURRENT_VERSION` не менять.

- [ ] **Step 4: Запустить app и compile-проверку UI**

Run: `./gradlew.bat :app:test :ui-desktop:compileKotlin --console=plain`

Expected: `BUILD SUCCESSFUL`; секция читается без запуска Compose window.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/org/oncraft/app/save/sections/MarketSaveSection.kt app/src/test/kotlin/org/oncraft/app/save/sections/MarketSaveSectionTest.kt app/src/main/kotlin/org/oncraft/app/Main.kt ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt
git commit -m "feat: save market stock in version one saves"
```

### Task 4: Продажа и остатки через render API и TCP bridge

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt:11-31,143-153`
- Modify: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt:445-473`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt:243-302`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionBoundary.kt:51-61,100-116,141-153`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt:361-378`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt:258-317,434-452`

**Interfaces:**
- Consumes: `MarketSlices.sell(facilityId, instanceId, qty)` и числовой `stock`.
- Produces:

```kotlin
RenderCommandKind.SELL_MARKET_ITEM
RenderMarketOffer(..., stock: Int? = null, sellPrice: Long = 0, sellableInstanceIds: List<String> = emptyList())
```

- [ ] **Step 1: Добавить падающие JSON и validation тесты**

В `RenderJsonTest` расширить рыночный тест командой:

```kotlin
val sell = RenderCommand(
    commandId = "sell-1",
    kind = RenderCommandKind.SELL_MARKET_ITEM,
    targetId = "item-instance-1",
    quantity = 1,
)
assertEquals(sell, RenderJson.decodeCommand(RenderJson.encode(sell)))
```

Снапшот предложения создать как:

```kotlin
RenderMarketOffer(
    templateId = "laser_mk1",
    kind = "MODULE",
    price = 100,
    ownedCount = 2,
    canBuy = true,
    stock = 3,
    sellPrice = 50,
    sellableInstanceIds = listOf("item-instance-1"),
)
```

Добавить decode старого JSON без новых полей:

```kotlin
val oldOffer = RenderJson.decodeServerMessage(
    """{"schemaVersion":1,"sequence":1,"tick":0,"systemId":"sol","worldPhase":"PLANNING","ships":[],"bodies":[],"interaction":{"credits":0,"market":{"offers":[{"templateId":"laser_mk1","kind":"MODULE","price":100,"ownedCount":0,"canBuy":true}]}},"type":"SNAPSHOT"}""",
) as RenderSnapshot
assertEquals(null, oldOffer.interaction?.market?.offers?.single()?.stock)
assertEquals(0, oldOffer.interaction?.market?.offers?.single()?.sellPrice)
assertEquals(emptyList(), oldOffer.interaction?.market?.offers?.single()?.sellableInstanceIds)
```

В `CommandGateTest` параметризовать текущий рыночный тест на `BUY_MARKET_ITEM` и `SELL_MARKET_ITEM`: для обоих `targetId = null` даёт `INVALID_TARGET_ID`, `quantity = 0` даёт `INVALID_QUANTITY`.

- [ ] **Step 2: Добавить падающий TCP сценарий продажи и дедупликации**

В `ExternalInteractionE2ETest` задать первому предложению `stock = 3`. После существующих проверок покупки добавить:

```kotlin
val boughtOffer = bought.snapshot.interaction?.market?.offers?.first()
assertEquals(2, boughtOffer?.stock)
val instanceId = boughtOffer?.sellableInstanceIds?.single().orEmpty()
assertTrue(instanceId.isNotBlank())
assertEquals(50, boughtOffer?.sellPrice)

val sold = fixture.command(
    client,
    RenderCommand(
        commandId = "market-sell",
        kind = RenderCommandKind.SELL_MARKET_ITEM,
        targetId = instanceId,
        quantity = 1,
    ),
)
assertTrue(sold.ack.accepted)
assertEquals(450, sold.snapshot.interaction?.credits)
assertEquals(0, sold.snapshot.interaction?.market?.offers?.first()?.ownedCount)
assertEquals(3, sold.snapshot.interaction?.market?.offers?.first()?.stock)

val repeated = fixture.commandWithoutSnapshot(
    client,
    RenderCommand(
        commandId = "market-sell",
        kind = RenderCommandKind.SELL_MARKET_ITEM,
        targetId = instanceId,
        quantity = 1,
    ),
)
assertTrue(repeated.accepted)
assertEquals(450, fixture.player().credits)
assertEquals(0, fixture.player().inventory.totalCount("laser_mk1"))
```

- [ ] **Step 3: Убедиться, что новые тесты падают**

Run: `./gradlew.bat :render-api:test :render-bridge:test --tests "org.oncraft.render.bridge.ExternalInteractionE2ETest" --console=plain`

Expected: compilation FAIL, `SELL_MARKET_ITEM` unresolved; после добавления enum тест падает на маршрутизации/проекции до реализации остальных частей.

- [ ] **Step 4: Реализовать аддитивный контракт и маршрутизацию**

В `RenderContract` добавить `SELL_MARKET_ITEM` после `BUY_MARKET_ITEM`, а в конец `RenderMarketOffer`:

```kotlin
val stock: Int? = null,
val sellPrice: Long = 0,
val sellableInstanceIds: List<String> = emptyList(),
```

В `CommandGate` объявить `MARKET_COMMANDS = setOf(BUY_MARKET_ITEM, SELL_MARKET_ITEM)` и использовать его в проверке положительного `quantity`, `INTERACTION_COMMANDS` и `TARGET_COMMANDS`. Существующий механизм ACK cache не переписывать.

В `InteractionBoundary` добавить импорт `SellResult` и `kotlin.math.roundToLong`, dispatch:

```kotlin
RenderCommandKind.SELL_MARKET_ITEM -> sellMarketItem(command)
```

Проекция каждого предложения:

```kotlin
stock = offer.stock,
sellPrice = (offer.price * currentMarket.sellMultiplier).roundToLong(),
sellableInstanceIds = player.inventory.findByTemplate(offer.templateId)
    .map { it.id }
    .sorted(),
canBuy = offer.stock != 0 && player.activeShip?.hullId != null &&
    player.credits >= offer.price &&
    MarketAccess.canBuy(player, tab, offer, playerTier, currentMarket.factionId),
```

Добавить обработчик:

```kotlin
private suspend fun sellMarketItem(command: RenderCommand): Result<*> {
    val facilityId = when (val current = galaxy.current()) {
        is Result.Failure -> return current
        is Result.Success -> current.value.currentFacilityId
            ?: return Result.Failure(OnCraftError.WrongLocation("Market sale requires a facility"))
    }
    return when (val result = markets.sell(facilityId, command.targetId!!, command.quantity!!)) {
        is SellResult.Success -> Result.Success(Unit)
        else -> Result.Failure(
            OnCraftError.ValidationError("Market sale rejected: ${result::class.simpleName}"),
        )
    }
}
```

- [ ] **Step 5: Запустить проверки render-модулей**

Run: `./gradlew.bat :render-api:check :render-bridge:check --console=plain`

Expected: `BUILD SUCCESSFUL`, включая JaCoCo gates и реальный loopback TCP test.

- [ ] **Step 6: Commit**

```bash
git add render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionBoundary.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt
git commit -m "feat: expose market sales and stock to renderer"
```

### Task 5: Контент и доказательный buy-sell цикл демо-бота

**Files:**
- Modify: `content/markets/earth_market.json`
- Modify: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoScenario.kt:371-415`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoScenarioTest.kt:760-828,1231-1375`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoCommanderTest.kt:49-64`

**Interfaces:**
- Consumes: новые поля `RenderMarketOffer` и `RenderCommandKind.SELL_MARKET_ITEM`.
- Produces: стадия `DemoStage.MARKET` подтверждает кредиты, `ownedCount`, `stock` и продажу купленного `instanceId`; число стадий остаётся 8.

- [ ] **Step 1: Переписать рыночные тесты на полный цикл**

В успешном unit-сценарии использовать последовательность снапшотов:

```kotlin
val initialOffer = RenderMarketOffer(
    "laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true,
    stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
)
val boughtOffer = initialOffer.copy(
    ownedCount = 1,
    stock = 2,
    sellableInstanceIds = listOf("bought-item"),
)
val soldOffer = initialOffer.copy()
```

После `runMarket()` ожидать команды:

```kotlin
assertEquals(
    listOf(
        RenderCommandKind.LEAVE_FACILITY,
        RenderCommandKind.ENTER_FACILITY,
        RenderCommandKind.BUY_MARKET_ITEM,
        RenderCommandKind.SELL_MARKET_ITEM,
    ),
    transport.commands.map { it.kind },
)
assertEquals("laser_mk1", transport.commands[2].targetId)
assertEquals("bought-item", transport.commands[3].targetId)
assertEquals(1, transport.commands[3].quantity)
```

Проверить журнал: `creditsBefore=500`, `creditsAfterPurchase=400`, `creditsAfterSale=450`, `stockBefore=3`, `stockAfterPurchase=2`, `stockAfterSale=3`.

Добавить общие тестовые helpers в `DemoScenarioTest`:

```kotlin
private fun marketSnapshot(sequence: Long, credits: Long, offer: RenderMarketOffer) = demoSnapshot(
    sequence = sequence,
    location = demoFacilityLocation("earth_market"),
    interaction = RenderInteraction(credits = credits, market = RenderMarket(listOf(offer))),
)

private fun marketTransport(
    enteredOffer: RenderMarketOffer,
    vararg following: RenderSnapshot,
    rejectedKinds: Set<RenderCommandKind> = emptySet(),
) = ScriptedTransport(
    initialSnapshot = demoSnapshot(
        location = demoFacilityLocation("earth_bar"),
        interaction = RenderInteraction(credits = 500),
    ),
    snapshots = mutableListOf(
        demoSnapshot(
            sequence = 2,
            location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
        ),
        marketSnapshot(sequence = 3, credits = 500, offer = enteredOffer),
        *following,
    ),
    rejectedKinds = rejectedKinds,
)
```

Добавить негативные сценарии с конкретными проверками:

```kotlin
@Test
fun `purchase with unchanged stock is stuck`() {
    val initial = RenderMarketOffer(
        "laser_mk1", "MODULE", 100, 0, true,
        stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
    )
    val inconsistent = initial.copy(
        ownedCount = 1,
        stock = 3,
        sellableInstanceIds = listOf("bought-item"),
    )
    val transport = marketTransport(initial, marketSnapshot(4, 400, inconsistent))

    val error = assertFailsWith<DemoException> {
        withScenario(transport, "market-stock-mismatch") { it.runMarket() }
    }

    assertTrue(error.message.orEmpty().contains("STUCK"))
    assertTrue(transport.commands.none { it.kind == RenderCommandKind.SELL_MARKET_ITEM })
}

@Test
fun `rejected sale fails immediately`() {
    val initial = RenderMarketOffer(
        "laser_mk1", "MODULE", 100, 0, true,
        stock = 3, sellPrice = 50, sellableInstanceIds = emptyList(),
    )
    val bought = initial.copy(ownedCount = 1, stock = 2, sellableInstanceIds = listOf("bought-item"))
    val transport = marketTransport(
        initial,
        marketSnapshot(4, 400, bought),
        rejectedKinds = setOf(RenderCommandKind.SELL_MARKET_ITEM),
    )

    val error = assertFailsWith<DemoException> {
        withScenario(transport, "market-sale-rejected") { it.runMarket() }
    }

    assertTrue(error.message.orEmpty().contains("DOMAIN_REJECTED"))
}

@Test
fun `zero stock module is not selected`() {
    val empty = RenderMarketOffer(
        "laser_mk1", "MODULE", 100, 0, false,
        stock = 0, sellPrice = 50, sellableInstanceIds = emptyList(),
    )
    val transport = marketTransport(empty)

    val error = assertFailsWith<DemoException> {
        withScenario(transport, "market-zero-stock") { it.runMarket() }
    }

    assertTrue(error.message.orEmpty().contains("No affordable module"))
    assertTrue(transport.commands.none { it.kind == RenderCommandKind.BUY_MARKET_ITEM })
}
```

В общем `run()` добавить проверку порядка:

```kotlin
val commandKinds = transport.commands.map { it.kind }
assertTrue(commandKinds.indexOf(RenderCommandKind.SELL_MARKET_ITEM) >
    commandKinds.indexOf(RenderCommandKind.BUY_MARKET_ITEM))
assertTrue(commandKinds.indexOf(RenderCommandKind.SELL_MARKET_ITEM) <
    commandKinds.lastIndexOf(RenderCommandKind.LEAVE_FACILITY))
```

В `DemoCommanderTest` добавить:

```kotlin
@Test
fun `market sale command retains instance and quantity`() {
    val transport = ScriptedTransport()
    DemoJournal(runDir).use { journal ->
        DemoCommander(transport, journal).call(
            DemoStage.MARKET,
            RenderCommandKind.SELL_MARKET_ITEM,
            targetId = "instance-1",
            quantity = 1,
        )
    }

    assertEquals("instance-1", transport.commands.single().targetId)
    assertEquals(1, transport.commands.single().quantity)
}
```

- [ ] **Step 2: Убедиться, что тесты падают**

Run: `./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoScenarioTest" --console=plain`

Expected: FAIL, бот завершает стадию после покупки и не отправляет продажу.

- [ ] **Step 3: Реализовать выбор конечного предложения и подтверждение сделок**

В `runMarket()` выбирать:

```kotlin
val offer = interaction.market!!.offers.firstOrNull {
    it.kind == "MODULE" && it.canBuy && it.stock?.let { stock -> stock > 0 } == true &&
        it.price <= interaction.credits
} ?: fail(DemoStage.MARKET, "No affordable module is available at $EARTH_MARKET_ID")
val creditsBefore = interaction.credits
val ownedBefore = offer.ownedCount
val stockBefore = offer.stock!!
val instancesBefore = offer.sellableInstanceIds.toSet()
```

После покупки ждать одновременного подтверждения:

```kotlin
val bought = waiter.await(DemoStage.MARKET, "confirmed market purchase", stageTimeout) { snapshot ->
    val current = snapshot.interaction?.market?.offers
        ?.firstOrNull { it.templateId == offer.templateId } ?: return@await false
    val newIds = current.sellableInstanceIds.toSet() - instancesBefore
    snapshot.sequence > entered.sequence &&
        snapshot.interaction?.credits == creditsBefore - offer.price &&
        current.ownedCount == ownedBefore + 1 &&
        current.stock == stockBefore - 1 &&
        newIds.size == 1
}
val boughtOffer = bought.interaction!!.market!!.offers.single { it.templateId == offer.templateId }
val instanceId = (boughtOffer.sellableInstanceIds.toSet() - instancesBefore).single()
```

Отправить продажу и ждать:

```kotlin
commander.call(
    DemoStage.MARKET,
    RenderCommandKind.SELL_MARKET_ITEM,
    targetId = instanceId,
    quantity = 1,
)
val sold = waiter.await(DemoStage.MARKET, "confirmed market sale", stageTimeout) { snapshot ->
    val current = snapshot.interaction?.market?.offers
        ?.firstOrNull { it.templateId == offer.templateId } ?: return@await false
    snapshot.sequence > bought.sequence &&
        snapshot.interaction?.credits == creditsBefore - offer.price + offer.sellPrice &&
        current.ownedCount == ownedBefore &&
        current.stock == stockBefore &&
        instanceId !in current.sellableInstanceIds
}
```

Добавить два `journal.transition`: покупка с полями `creditsBefore`, `creditsAfterPurchase`, `ownedBefore`, `ownedAfterPurchase`, `stockBefore`, `stockAfterPurchase`, `instanceId`; продажа с `creditsAfterSale`, `ownedAfterSale`, `stockAfterSale`, `sellPrice`, `instanceId`. Не менять `DemoBotMain.pass(stages = 8)`.

В `earth_market.json` установить всем MODULE `stock = 3`, всем ITEM `stock = 20`, всем HULL `stock = 1`, сохранив остальные поля и порядок предложений. Проверить JSON через существующий content loader, не ручным поиском значений.

- [ ] **Step 4: Запустить узкие и content-проверки**

Run: `./gradlew.bat :demo-bot:check :slices-content:test :content-validator:test --console=plain`

Expected: `BUILD SUCCESSFUL`; все стартовые предложения загружаются с заданными конечными остатками.

- [ ] **Step 5: Commit**

```bash
git add content/markets/earth_market.json demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoScenario.kt demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoScenarioTest.kt demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoCommanderTest.kt
git commit -m "feat: verify market buy and sell round trip"
```

### Task 6: Документация и полная headless-приёмка

**Files:**
- Modify: `docs/SAVE_FORMAT.md`
- Modify: `ARCHITECTURE.md`
- Modify: `docs/superpowers/plans/2026-11-04-market-stock-trading.md`
- Modify: `AGENTS.md`, только если фактическая карта save-секций после реализации отличается от описанной

**Interfaces:**
- Consumes: реализованные Tasks 1-5 и фактические результаты команд.
- Produces: документация соответствует коду; полный `check` и `./demo.bat` подтверждают отсутствие регрессий.

- [x] **Step 1: Обновить контрактную документацию**

В `docs/SAVE_FORMAT.md` перечислить секции `player`, `galaxy`, `rng`, `multiplayer`, `instances`, `market`; добавить точный пример:

```json
"market": {
  "earth_market": {
    "laser_mk1": 3,
    "food": 20
  }
}
```

Зафиксировать: секция необязательна, save остаётся v1, миграций нет, отрицательные значения отклоняются, отсутствующие записи берутся из контента.

В `ARCHITECTURE.md` добавить к render contract `SELL_MARKET_ITEM(targetId=instanceId, quantity>0)`, поля `stock/sellPrice/sellableInstanceIds` и правило, что `MarketSlices` владеет остатками и атомарно меняет их с игроком. Не копировать устаревшие количества тестов.

- [x] **Step 2: Запустить полный набор JVM/headless проверок**

```bash
./gradlew.bat check --console=plain
```

Expected: `BUILD SUCCESSFUL`; никаких видимых окон и native audio smoke.

- [x] **Step 3: Запустить демо и проверить изоляцию save**

Если `saves/player.json` существует, вычислить SHA-256 до запуска. Запустить:

```bash
./demo.bat
```

Expected: `OnCraft demo PASS`, журнал завершается `[PASS] Demo completed stages=8`; в `MARKET` присутствуют подтверждённые покупка и продажа, `stockBefore=3`, `stockAfterPurchase=2`, `stockAfterSale=3`. После завершения проверить неизменный SHA-256 обычного save и отсутствие слушающего демо-порта/остаточных процессов.

- [x] **Step 4: Проверить diff и отметить выполненные шаги**

```bash
git diff --check
git status --short
```

Отметить выполненные checkbox только для реально выполненных и проверенных шагов. Не утверждать ручную визуальную приёмку: она не запускалась.

- [x] **Step 5: Commit**

```bash
git add docs/SAVE_FORMAT.md ARCHITECTURE.md AGENTS.md docs/superpowers/plans/2026-11-04-market-stock-trading.md
git commit -m "docs: document market stock and sale contract"
```

Если `AGENTS.md` не потребовал изменений, исключить его из `git add` и commit.
