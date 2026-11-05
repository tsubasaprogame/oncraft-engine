# Demo Player Bot Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить внешнего игрока-бота, который одной командой `demo.bat` проходит полёт, настоящий бой, посадку, диалог, production `corelib`, покупку модуля на рынке и взлёт, а результат проверяется по `PASS/FAIL` и журналам без скриншотов.

**Architecture:** Socket-only `RenderClient` выносится в `:render-client` без LWJGL. Новый `:demo-bot` разделяет TCP transport, уникальные команды/acknowledgements, ожидания snapshots, семистадийный сценарий и журнал. Рынок аддитивно добавляется в protocol schema 1 и исполняется bridge через production `MarketSlices.buy`. `demo.bat` запускает только headless bridge и бота на свободном loopback-порту с отдельным save-каталогом на прогон. Игровые правила и внутренние доменные API не используются ботом в обход protocol schema 1.

**Tech Stack:** Kotlin, Gradle Kotlin DSL, JUnit 5, kotlin.test, Jackson через `RenderJson`, Windows Batch, PowerShell, существующий `RenderTcpServer` и production content.

**Design spec:** `docs/superpowers/specs/2026-11-03-demo-player-bot-design.md`

## Global Constraints

- Работать только в `oncraft-master-consolidate`; не трогать другие копии проекта.
- Во время реализации владелец работает с драйвером видеокарты: **не запускать** `:render-lwjgl:run`, GLFW/OpenGL, видимые окна, `openAlSmoke` или GPU-проверки. JVM-тесты `:render-lwjgl` без запуска `main` разрешены.
- Не менять игровые формулы, баланс, Activity, dialogue content, save v1 или миграции. Настоящий игровой сбой фиксировать как `FAIL`, не подгонять механику.
- Не запускать видимый рендер одновременно с ботом: `RenderTcpServer` одноклиентский и новое подключение отключает предыдущего клиента. Сервер в этой задаче не расширять.
- Сохранить незакоммиченные изменения shield HUD и шесть предсуществующих render-файлов автопилота. Не откатывать и не перезаписывать чужую работу.
- Не выполнять commit или push без отдельной просьбы владельца.
- Каждое поведение сначала проверять failing-тестом, затем реализовывать минимально и повторять тест.
- Для команд Gradle в Git Bash использовать:

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
```

---

### Task 1: Opt-in фиксированный seed

**Files:**
- Create: `slices-core/src/test/kotlin/org/oncraft/app/slices/core/AppConfigSeedTest.kt`
- Modify: `slices-core/src/main/kotlin/org/oncraft/app/slices/core/AppConfig.kt:46-86`
- Modify: `render-bridge/build.gradle.kts:43-57`

**Interfaces:**
- Produces: `AppConfig.readGameSeed(fallback: () -> Long = System::currentTimeMillis): Long`.
- Consumes: opt-in `System.getProperty("oncraft.seed")`; корректный trimmed `Long` имеет приоритет, отсутствующее/некорректное значение вызывает fallback.
- `:render-bridge:run` пробрасывает `oncraft.seed` и позволяет переопределить `oncraft.saves.dir`; без свойств сохраняются текущие defaults.

- [ ] **Step 1: Написать failing-тесты валидного, отсутствующего и некорректного seed**

```kotlin
package org.oncraft.app.slices.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class AppConfigSeedTest {
    private val key = "oncraft.seed"

    @AfterEach
    fun cleanup() {
        System.clearProperty(key)
    }

    @Test
    fun `valid property overrides fallback and is trimmed`() {
        System.setProperty(key, "  -42  ")
        assertEquals(-42L, AppConfig.readGameSeed { error("fallback must not run") })
    }

    @Test
    fun `missing property uses current fallback`() {
        System.clearProperty(key)
        assertEquals(123L, AppConfig.readGameSeed { 123L })
    }

    @Test
    fun `garbage uses fallback instead of crashing`() {
        System.setProperty(key, "not-a-long")
        assertEquals(456L, AppConfig.readGameSeed { 456L })
    }

    @Test
    fun `default and fromArgs use the property`() {
        System.setProperty(key, "789")
        assertEquals(789L, AppConfig.default().gameSeed)
        assertEquals(789L, AppConfig.fromArgs(emptyArray()).gameSeed)
    }
}
```

- [ ] **Step 2: Запустить RED**

```bash
./gradlew.bat :slices-core:test --tests "org.oncraft.app.slices.core.AppConfigSeedTest" --console=plain
```

Expected: compilation FAIL, `readGameSeed` отсутствует.

- [ ] **Step 3: Реализовать чтение без изменения default-поведения**

В companion `AppConfig` добавить:

```kotlin
fun readGameSeed(fallback: () -> Long = System::currentTimeMillis): Long =
    System.getProperty("oncraft.seed")?.trim()?.toLongOrNull() ?: fallback()
```

В `default()` и `fromArgs()` заменить только `gameSeed = System.currentTimeMillis()` на `gameSeed = readGameSeed()`.

- [ ] **Step 4: Пробросить seed и изолированный save path в bridge**

В `render-bridge/build.gradle.kts` заменить безусловный save default:

```kotlin
systemProperty(
    "oncraft.saves.dir",
    System.getProperty("oncraft.saves.dir") ?: rootDir.resolve("saves").absolutePath,
)
```

Добавить `"oncraft.saves.dir"` и `"oncraft.seed"` в существующий список пробрасываемых свойств. Обычный запуск без этих свойств должен по-прежнему использовать `<root>/saves` и wall-clock seed.

- [ ] **Step 5: Запустить GREEN**

```bash
./gradlew.bat :slices-core:test :render-bridge:compileKotlin --console=plain
```

Expected: `BUILD SUCCESSFUL`; тесты seed проходят, bridge компилируется без запуска игрового процесса.

---

### Task 2: Общий socket-only `:render-client`

**Files:**
- Modify: `settings.gradle.kts:82-85`
- Create: `render-client/build.gradle.kts`
- Move: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/RenderClient.kt` → `render-client/src/main/kotlin/org/oncraft/render/client/RenderClient.kt`
- Move: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/RenderClientTest.kt` → `render-client/src/test/kotlin/org/oncraft/render/client/RenderClientTest.kt`
- Modify: `render-lwjgl/build.gradle.kts:67-82`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/LwjglMain.kt`
- Modify: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/ClientCommandRuntime.kt`

**Interfaces:**
- Produces: `org.oncraft.render.client.RenderClient` с неизменными `send`, `ackFor`, `protocolError`, `close` и snapshot sink.
- `:render-client` зависит только от `:render-api` и test libraries; в нём нет LWJGL, GLFW, OpenGL и audio dependencies.

- [ ] **Step 1: Зафиксировать существующее поведение клиента перед переносом**

```bash
./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.RenderClientTest" --console=plain
```

Expected: PASS до переноса. Это baseline, не запуск LWJGL window.

- [ ] **Step 2: Подключить модуль и перенести исходник/тест**

Добавить `include(":render-client")` после `:render-api`. Перенести оба файла, заменить package на `org.oncraft.render.client`; тело `RenderClient` и все существующие тесты сохранить без переписывания протокола.

`render-client/build.gradle.kts`:

```kotlin
plugins {
    alias(libs.plugins.kotlin.jvm)
    id("jacoco")
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    violationRules {
        rule { limit { counter = "LINE"; value = "COVEREDRATIO"; minimum = "0.80".toBigDecimal() } }
        rule { limit { counter = "BRANCH"; value = "COVEREDRATIO"; minimum = "0.75".toBigDecimal() } }
    }
}

tasks.check { dependsOn(tasks.jacocoTestReport, tasks.jacocoTestCoverageVerification) }

dependencies {
    api(project(":render-api"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
```

Добавить `implementation(project(":render-client"))` в `:render-lwjgl`, импортировать `org.oncraft.render.client.RenderClient` в `LwjglMain.kt` и `ClientCommandRuntime.kt`.

- [ ] **Step 3: Запустить перенесённые тесты и компиляцию потребителя**

```bash
./gradlew.bat :render-client:check :render-lwjgl:test :render-lwjgl:compileKotlin --console=plain
```

Expected: `BUILD SUCCESSFUL`, включая LINE/BRANCH gates `:render-client`; тестовый classpath клиента не требует нативных библиотек.

---

### Task 3: Журнал и транспортная граница `:demo-bot`

**Files:**
- Modify: `settings.gradle.kts`
- Create: `demo-bot/build.gradle.kts`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoEvent.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoJournal.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoTransport.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/RenderClientDemoTransport.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoCommander.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/SnapshotWaiter.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoJournalTest.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoCommanderTest.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/SnapshotWaiterTest.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/RenderClientDemoTransportTest.kt`

**Interfaces:**

```kotlin
interface DemoTransport : AutoCloseable {
    fun latestSnapshot(): RenderSnapshot?
    fun send(command: RenderCommand): CommandAck
    fun awaitNextSnapshot(afterSequence: Long, timeout: Duration): RenderSnapshot
    fun protocolError(): RenderProtocolError?
}

class DemoCommander(private val transport: DemoTransport, private val journal: DemoJournal) {
    fun call(
        stage: DemoStage,
        kind: RenderCommandKind,
        x: Int? = null,
        y: Int? = null,
        slotIndex: Int? = null,
        targetId: String? = null,
        sessionId: String? = null,
        choiceId: String? = null,
    ): CommandAck
}

class SnapshotWaiter(private val transport: DemoTransport, private val journal: DemoJournal) {
    fun await(
        stage: DemoStage,
        description: String,
        timeout: Duration,
        predicate: (RenderSnapshot) -> Boolean,
    ): RenderSnapshot
}
```

`DemoCommander.call` собирает существующий `RenderCommand` и назначает уникальный `bot-%06d`; второго protocol или отдельного command builder не появляется.

- [ ] **Step 1: Создать модуль с application и quality gates**

Добавить `include(":demo-bot")`. В `demo-bot/build.gradle.kts` подключить `kotlin.jvm`, `application`, `jacoco`; gates LINE ≥ 80 % и BRANCH ≥ 75 % как в `:render-client`.

```kotlin
application { mainClass.set("org.oncraft.demo.bot.DemoBotMainKt") }

tasks.named<JavaExec>("run") {
    workingDir = rootDir
    listOf("oncraft.render.port", "oncraft.demo.runDir").forEach { name ->
        System.getProperty(name)?.let { systemProperty(name, it) }
    }
}

dependencies {
    implementation(project(":render-client"))
    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
}
```

- [ ] **Step 2: Написать failing-тесты журнала**

`DemoEvent` содержит `sequence`, `tick`, `stage`, `type`, `message`, `fields: Map<String, String>`. `DemoJournal` пишет одно JSON-событие на строку через `RenderJson.encode`, параллельно читаемую строку в консоль/`demo.log`, и имеет `pass`/`fail`.

Тесты должны доказать:

```kotlin
@Test fun `jsonl contains exactly one complete event per line`()
@Test fun `command ack and transition retain relevant fields`()
@Test fun `repeated unchanged observation is not logged`()
@Test fun `heartbeat is logged only after ninety waiting ticks`()
@Test fun `pass and fail are explicit terminal events`()
```

Для повторяющихся наблюдений использовать маленький `StateChangeLogger`, который сравнивает ключ и компактное значение; сам waiter не пишет каждый принятый snapshot.

Run:

```bash
./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoJournalTest" --console=plain
```

Expected RED до реализации, GREEN после. Временный каталог создавать JUnit `@TempDir`; тест не пишет в обычные saves.

- [ ] **Step 3: Написать failing-тесты команд и ожиданий**

Fake `DemoTransport` возвращает scripted ack/snapshots. Проверить:

```kotlin
@Test fun `command ids are unique and sequential within run`()
@Test fun `accepted acknowledgement is logged and returned`()
@Test fun `rejected command fails immediately with stage and code`()
@Test fun `protocol error and disconnect abort waiting`()
@Test fun `wait returns only snapshot matching predicate`()
@Test fun `unchanged state reaches STUCK instead of waiting forever`()
```

`await` использует wall-clock deadline, а heartbeat — разницу игровых `tick`; 90 тиков ожидания не путать с 90 реальными миллисекундами. Тест timeout должен использовать короткий `Duration`, не замедлять suite на минуты.

Реализовать минимально, затем запустить:

```bash
./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoCommanderTest" --tests "org.oncraft.demo.bot.SnapshotWaiterTest" --console=plain
```

Expected: PASS.

- [ ] **Step 4: Проверить настоящий TCP-адаптер без игры и OpenGL**

`RenderClientDemoTransport` хранит latest snapshot, коалесцирует сигналы о новых snapshots и не создаёт неограниченную очередь. `send` ждёт именно acknowledgement с `command.commandId`; timeout, `protocolError()` и disconnect дают диагностируемую ошибку. `close` закрывает только общий `RenderClient`.

В `RenderClientDemoTransportTest` поднять loopback fake server по образцу `RenderClientTest`: принять `SET_AUTOPILOT`, вернуть `CommandAck` и два `RenderSnapshot`, проверить latest/awaitNext. Отдельный тест закрывает socket и проверяет `DISCONNECTED`.

```bash
./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.RenderClientDemoTransportTest" --console=plain
```

Expected: PASS; никакой LWJGL/GPU process не запускается.

---

### Task 4: Полёт и настоящий бой через команды

**Files:**
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoStage.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoScenario.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoScenarioTest.kt`
- Create: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoSnapshots.kt`

**Interfaces:**
- Итоговый `DemoScenario(commander, waiter, transport, journal).run()` выполняет семь стадий по очереди; в этой задаче сначала реализуются `FLIGHT` и `COMBAT`.
- Бот видит только `RenderSnapshot`, `CommandAck`, `RenderProtocolError`; production session/domain в dependencies не добавляются.

- [ ] **Step 1: Добавить failing-тесты полёта**

Создать compact `RenderSnapshot` factory с игроком, Землёй и NPC. Тесты:

```kotlin
@Test fun `autopilot acknowledgement alone does not prove movement`()
@Test fun `flight completes after player coordinates change`()
@Test fun `missing player or landing body fails with stage diagnostic`()
```

Сценарий выбирает существующую Землю как autopilot target, отправляет `SET_AUTOPILOT`, ждёт accepted ack, затем сравнивает `RenderPoint` игрока с baseline. Повторный snapshot с теми же координатами не завершает стадию.

- [ ] **Step 2: Добавить failing-тесты боя по identity цели**

Тестовые последовательности должны покрыть:

```kotlin
@Test fun `combat assigns every available weapon and observes player shot`()
@Test fun `damage to another npc does not count as selected target damage`()
@Test fun `same target keeps baseline even when ship list order changes`()
@Test fun `combat ends only with live player and confirmed target damage`()
@Test fun `player death fails even if target was damaged`()
@Test fun `ninety turns without resolution fail instead of looping`()
```

Реализация:

1. Выбрать ближайшего живого NPC по текущим координатам, сохранить `targetId` и его `hullHp`.
2. `START_COMBAT(targetId)`, затем `SET_WEAPON_TARGET(slotIndex, targetId)` для каждого `player.weapons`.
3. В `PLANNING` отправлять `START_TURN`, ждать `RESOLVING` и следующий `PLANNING`.
4. Подтвердить хотя бы один `lastShots` с `shooterId == player.id`; подтвердить уменьшение `hullHp` именно `targetId`.
5. `shieldReductionPercent` только логировать; не вычитать его из HP. Броню/модули не вычислять.
6. Завершить при исчезнувшем combat state и живом игроке; максимум 90 ходов.

Run:

```bash
./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoScenarioTest" --console=plain
```

Expected: RED до сценария, затем GREEN без изменения игровых модулей.

---

### Task 5a: Аддитивный market protocol и настоящая покупка через bridge

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Modify: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionBoundary.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/CommandGate.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/BridgeMain.kt`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/InteractionSnapshotProviderTest.kt`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/CommandGateTest.kt`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/ExternalInteractionE2ETest.kt`

**Interfaces:**
- Consumes: `MarketSlices.market(facilityId): Market?`, `MarketSlices.buy(facilityId, templateId, qty): BuyResult`, `MarketAccess.canBuy(...)`, `Inventory.totalCount(templateId)`.
- Produces: `RenderCommandKind.BUY_MARKET_ITEM`, `RenderCommand.quantity: Int? = null`, `RenderInteraction.market: RenderMarket? = null`.
- Produces: `RenderMarket(offers: List<RenderMarketOffer>)` и `RenderMarketOffer(templateId: String, kind: String, price: Long, ownedCount: Int, canBuy: Boolean)`.
- Команда бота: `targetId = templateId`, `quantity = 1`; `RENDER_SCHEMA_VERSION` остаётся `1`.

- [ ] **Step 1: Добавить failing JSON contract test**

В `RenderJsonTest.kt` добавить:

```kotlin
@Test
fun `market command and projection survive schema one json round trip`() {
    val command = RenderCommand(
        commandId = "buy-1",
        kind = RenderCommandKind.BUY_MARKET_ITEM,
        targetId = "laser_mk1",
        quantity = 1,
    )
    val snapshot = RenderSnapshot(
        sequence = 13,
        tick = 390,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
        interaction = RenderInteraction(
            credits = 500,
            market = RenderMarket(
                offers = listOf(
                    RenderMarketOffer("laser_mk1", "MODULE", 100, ownedCount = 2, canBuy = true),
                ),
            ),
        ),
    )

    assertEquals(command, RenderJson.decodeCommand(RenderJson.encode(command)))
    assertEquals(snapshot, RenderJson.decodeServerMessage(RenderJson.encode(snapshot)))
    assertEquals(RENDER_SCHEMA_VERSION, command.schemaVersion)
}
```

Run: `./gradlew.bat :render-api:test --tests "org.oncraft.render.api.RenderJsonTest" --console=plain`
Expected: compilation FAIL, потому что market DTO/enum/quantity ещё отсутствуют.

- [ ] **Step 2: Реализовать только additive contract**

В `RenderContract.kt` добавить `BUY_MARKET_ITEM` в конец `RenderCommandKind`, добавить DTO рядом с `RenderInteraction` и optional-поля без изменения существующих defaults:

```kotlin
data class RenderInteraction(
    val credits: Long,
    val dialogue: RenderDialogue? = null,
    val activities: List<RenderActivitySummary> = emptyList(),
    val market: RenderMarket? = null,
)

data class RenderMarket(
    val offers: List<RenderMarketOffer> = emptyList(),
)

data class RenderMarketOffer(
    val templateId: String,
    val kind: String,
    val price: Long,
    val ownedCount: Int,
    val canBuy: Boolean,
)
```

В `RenderCommand` перед `type` добавить `val quantity: Int? = null`. Повторить Step 1: Expected PASS; старые JSON-тесты также должны остаться зелёными.

- [ ] **Step 3: Добавить failing validation и projection/dispatch tests**

В `CommandGateTest.kt` проверить, что покупка без target получает `INVALID_TARGET_ID`, а с `quantity = 0` — `INVALID_QUANTITY`:

```kotlin
@Test
fun `market command requires template and positive quantity`() {
    val gate = CommandGate()
    val missingTarget = RenderCommand(
        commandId = "buy-no-target",
        kind = RenderCommandKind.BUY_MARKET_ITEM,
        quantity = 1,
    )
    val invalidQuantity = RenderCommand(
        commandId = "buy-zero",
        kind = RenderCommandKind.BUY_MARKET_ITEM,
        targetId = "laser_mk1",
        quantity = 0,
    )

    assertEquals("INVALID_TARGET_ID", gate.submit(missingTarget)?.code)
    assertEquals("INVALID_QUANTITY", gate.submit(invalidQuantity)?.code)
}
```

В `InteractionSnapshotProviderTest.kt` расширить fixture настоящим `MarketSlices` с `earth_market` и одним `MarketOffer(MODULE, "laser_mk1", price = 100)`, позволить выбрать начальную facility и передать игроку `ShipInstance("player-ship", "scout", hullId = "hull_mk1")`. Добавить тест:

```kotlin
@Test
fun `market projection and purchase use production slices and exact ownership`() = runBlocking {
    val player = PlayerState.Active(
        playerId = PLAYER_ID,
        credits = 500,
        ship = ShipInstance("player-ship", "scout", hullId = "hull_mk1"),
    )
    val f = fixture(player = player, initialFacilityId = MARKET_FACILITY_ID)
    try {
        val provider = f.provider()
        assertNull(provider.refresh())
        assertEquals(
            RenderMarketOffer("laser_mk1", "MODULE", 100, ownedCount = 0, canBuy = true),
            provider.current().market?.offers?.single(),
        )

        val result = provider.dispatch(
            RenderCommand(
                commandId = "buy-module",
                kind = RenderCommandKind.BUY_MARKET_ITEM,
                targetId = "laser_mk1",
                quantity = 1,
            ),
        )

        assertIs<Result.Success<*>>(result)
        assertNull(provider.refresh())
        assertEquals(400, provider.current().credits)
        assertEquals(1, provider.current().market?.offers?.single()?.ownedCount)
        val updatedPlayer = f.playerEngine.current().getOrThrow() as PlayerState.Active
        assertEquals(1, updatedPlayer.inventory.totalCount("laser_mk1"))
    } finally {
        f.close()
    }
}
```

Добавить второй тест с `credits = 0`: `canBuy == false`, dispatch возвращает `Result.Failure`, сообщение содержит `NotEnoughCredits`, credits и inventory не меняются. В существующем тесте facility без рынка проверить `assertNull(provider.current().market)`.

Run: `./gradlew.bat :render-bridge:test --tests "org.oncraft.render.bridge.CommandGateTest" --tests "org.oncraft.render.bridge.InteractionSnapshotProviderTest" --console=plain`
Expected: compilation FAIL на новой команде/DTO либо assertion FAIL на отсутствующей market projection.

- [ ] **Step 4: Реализовать CommandGate и InteractionBoundary**

В `CommandGate` добавить `BUY_MARKET_ITEM` в `INTERACTION_COMMANDS` и `TARGET_COMMANDS`; в `validate` добавить:

```kotlin
command.kind == RenderCommandKind.BUY_MARKET_ITEM && (command.quantity ?: 0) <= 0 ->
    "INVALID_QUANTITY"
```

В `InteractionBoundary` добавить constructor dependency `private val markets: MarketSlices` и dispatch branch `RenderCommandKind.BUY_MARKET_ITEM -> buyMarketItem(command)`. Использовать production API:

```kotlin
private suspend fun buyMarketItem(command: RenderCommand): Result<*> {
    val facilityId = when (val current = galaxy.current()) {
        is Result.Failure -> return current
        is Result.Success -> current.value.currentFacilityId
            ?: return Result.Failure(OnCraftError.WrongLocation("Market purchase requires a facility"))
    }
    return when (val result = markets.buy(facilityId, command.targetId!!, command.quantity!!)) {
        is BuyResult.Success -> Result.Success(Unit)
        else -> Result.Failure(
            OnCraftError.ValidationError("Market purchase rejected: ${result::class.simpleName}"),
        )
    }
}
```

В `refresh` после чтения player/location получить `market = location.currentFacilityId?.let { markets.market(it) }`. Проецировать только существующий market:

```kotlin
val playerTier = player.activeShip?.hullId
    ?.let { Regex("(mk\\d)").find(it)?.groupValues?.get(1) }
val projectedMarket = market?.let { currentMarket ->
    RenderMarket(
        offers = currentMarket.tabs.flatMap { tab ->
            tab.offers.map { offer ->
                RenderMarketOffer(
                    templateId = offer.templateId,
                    kind = offer.kind.name,
                    price = offer.price,
                    ownedCount = player.inventory.totalCount(offer.templateId),
                    canBuy = player.activeShip?.hullId != null &&
                        player.credits >= offer.price &&
                        MarketAccess.canBuy(player, tab, offer, playerTier, currentMarket.factionId),
                )
            }
        },
    )
}
```

Передать `market = projectedMarket` в cached `RenderInteraction`. В `BridgeMain.kt` передать `markets = root.session.marketSlices`; так же обновить все test constructor calls. Не менять `MarketSlices`, `MarketEngine`, content или save.

Run Step 3 снова. Expected: PASS.

- [ ] **Step 5: Добавить настоящий TCP E2E для `earth_market`**

В `ExternalInteractionE2ETest.Fixture` добавить настоящий `MarketSlices` с facility id `earth_market`, offers `laser_mk1` за 100 и `laser_mk2` за 200 с `minTier = "mk2"`, вторую `Facility(EARTH_MARKET, "Market", FacilityType.MARKET)` и параметр `initialCredits`. Player fixture получает `ship = ShipInstance(PLAYER, "scout", hullId = "hull_mk1")`. Добавить тест:

```kotlin
@Test
fun `real TCP buys one module at earth market and rejects locked module`() = runBlocking {
    val fixture = Fixture(initialCredits = 500)
    try {
        TestClient(fixture.server.localPort).use { client ->
            client.readSnapshot()
            val requested = fixture.command(
                client,
                RenderCommand(commandId = "market-request", kind = RenderCommandKind.REQUEST_LANDING, targetId = PLANET),
            )
            assertTrue(requested.ack.accepted)
            fixture.session.tick(90).getOrThrow()
            fixture.runtime.publishSnapshot()
            client.readSnapshot()
            assertTrue(
                fixture.command(
                    client,
                    RenderCommand(commandId = "market-land", kind = RenderCommandKind.COMPLETE_LANDING, targetId = PLANET),
                ).ack.accepted,
            )
            val entered = fixture.command(
                client,
                RenderCommand(commandId = "market-enter", kind = RenderCommandKind.ENTER_FACILITY, targetId = EARTH_MARKET),
            )
            assertEquals(EARTH_MARKET, entered.snapshot.location.facilityId)
            assertEquals(0, entered.snapshot.interaction?.market?.offers?.first()?.ownedCount)

            val bought = fixture.command(
                client,
                RenderCommand(
                    commandId = "market-buy",
                    kind = RenderCommandKind.BUY_MARKET_ITEM,
                    targetId = "laser_mk1",
                    quantity = 1,
                ),
            )
            assertTrue(bought.ack.accepted)
            assertEquals(400, bought.snapshot.interaction?.credits)
            assertEquals(1, bought.snapshot.interaction?.market?.offers?.first()?.ownedCount)
            assertEquals(1, fixture.player().inventory.totalCount("laser_mk1"))

            val rejected = fixture.command(
                client,
                RenderCommand(
                    commandId = "market-buy-locked",
                    kind = RenderCommandKind.BUY_MARKET_ITEM,
                    targetId = "laser_mk2",
                    quantity = 1,
                ),
            )
            assertFalse(rejected.ack.accepted)
            assertEquals("DOMAIN_REJECTED", rejected.ack.code)
            assertTrue(rejected.ack.message.orEmpty().contains("Locked"))
            assertEquals(400, rejected.snapshot.interaction?.credits)
        }
    } finally {
        fixture.close()
    }
}
```

Run: `./gradlew.bat :render-api:check :render-bridge:test --console=plain`
Expected: `BUILD SUCCESSFUL`, включая оба внешних interaction tests; никакого renderer.

---

### Task 5: Посадка, диалог, production Activity, рынок и взлёт

**Files:**
- Modify: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoStage.kt`
- Modify: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoCommander.kt`
- Modify: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoJournal.kt`
- Modify: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoScenario.kt`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoCommanderTest.kt`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoJournalTest.kt`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoScenarioTest.kt`
- Modify: `demo-bot/src/test/kotlin/org/oncraft/demo/bot/DemoSnapshots.kt`
- Create: `demo-bot/src/main/kotlin/org/oncraft/demo/bot/DemoBotMain.kt`

**Interfaces:**
- Consumes: market DTO из Task 5a и существующие `DemoTransport`, `DemoCommander`, `SnapshotWaiter`, `DemoJournal`.
- Produces: `DemoStage.MARKET`, `DemoCommander.call(..., quantity: Int? = null)`, `DemoScenario.run()` с семью стадиями и `main` с exit code `0` только после полного `PASS`.
- Существующие частичные `runLanding/runDialogue/runReturn` и уже добавленные тесты сначала проверяются, а не принимаются на веру.

- [ ] **Step 1: Проверить частичные landing/dialogue/return и завершить RED для Activity**

Run: `./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoScenarioTest" --console=plain`
Expected на текущем partial source: compilation FAIL, потому что тесты уже вызывают отсутствующий `runActivity()`. Если landing/dialogue/return после компиляции выявят ошибки, добавить regression test и исправлять только их сценарную логику.

Посадка должна ждать `PLANNING` с `pendingLanding(earth)` перед `COMPLETE_LANDING`; dialogue выбирает первый enabled choice и не закрывает terminal повторно; return подтверждает `PLANET`, затем `SPACE`.

- [ ] **Step 2: Реализовать Activity до GREEN по уже написанным failing-тестам**

В `DemoScenario.kt` добавить `runActivity()` с identity `corelib`, turn-in proof и action budget:

```kotlin
fun runActivity() {
    var current = transport.latestSnapshot() ?: waiter.await(
        DemoStage.ACTIVITY,
        "initial activity snapshot",
        stageTimeout,
    ) { true }
    var activity = current.corelibOrNull()
        ?: fail(DemoStage.ACTIVITY, "Activity '$CORELIB_ID' is missing")
    if (activity.status == RenderActivityStatus.AVAILABLE) {
        if (!activity.canAccept) fail(DemoStage.ACTIVITY, "Activity '$CORELIB_ID' cannot be accepted")
        commander.call(DemoStage.ACTIVITY, RenderCommandKind.ACCEPT_ACTIVITY, targetId = CORELIB_ID)
        val previous = activity
        current = waiter.await(DemoStage.ACTIVITY, "corelib becomes active", stageTimeout) { snapshot ->
            snapshot.sequence > current.sequence && snapshot.corelibOrNull() != previous
        }
        activity = current.corelibOrNull()
            ?: fail(DemoStage.ACTIVITY, "Activity disappeared after accept")
    }

    var actions = 0
    while (true) {
        activity = current.corelibOrNull()
            ?: fail(DemoStage.ACTIVITY, "Activity disappeared before confirmed turn-in")
        journal.transition(
            DemoStage.ACTIVITY,
            "Activity step ${activity.currentStepId}",
            current.tick,
            fields = mapOf(
                "stepId" to activity.currentStepId.orEmpty(),
                "objective" to activity.objective.orEmpty(),
                "choices" to activity.choices.joinToString(",") { it.id },
            ),
        )
        if (activity.status == RenderActivityStatus.READY_TO_TURN_IN) {
            if (!activity.canTurnIn) fail(DemoStage.ACTIVITY, "Activity is ready but cannot be turned in")
            commander.call(DemoStage.ACTIVITY, RenderCommandKind.TURN_IN_ACTIVITY, targetId = CORELIB_ID)
            val completed = waiter.await(DemoStage.ACTIVITY, "corelib disappears after turn-in", stageTimeout) {
                it.sequence > current.sequence && it.interaction != null && it.corelibOrNull() == null
            }
            journal.transition(
                DemoStage.ACTIVITY,
                "Activity completed",
                completed.tick,
                fields = mapOf("credits" to completed.interaction?.credits.toString()),
            )
            return
        }

        val choice = activity.choices.firstOrNull { it.enabled }
        if (choice == null) {
            val previous = activity
            current = waiter.await(DemoStage.ACTIVITY, "automatic activity transition", stageTimeout) {
                it.sequence > current.sequence && it.corelibOrNull() != previous
            }
            continue
        }
        if (actions >= MAX_ACTIVITY_ACTIONS) {
            fail(DemoStage.ACTIVITY, "Activity did not finish within $MAX_ACTIVITY_ACTIONS actions")
        }
        commander.call(
            DemoStage.ACTIVITY,
            RenderCommandKind.CHOOSE_ACTIVITY,
            targetId = CORELIB_ID,
            choiceId = choice.id,
        )
        actions++
        val previous = activity
        current = waiter.await(DemoStage.ACTIVITY, "activity after choice $actions", stageTimeout) {
            it.sequence > current.sequence && it.corelibOrNull() != previous
        }
    }
}
```

Добавить private helpers/constants:

```kotlin
private fun RenderSnapshot.corelibOrNull(): RenderActivitySummary? =
    interaction?.activities?.firstOrNull { it.activityId == CORELIB_ID }

private companion object {
    const val CORELIB_ID = "corelib"
    const val MAX_ACTIVITY_ACTIONS = 60
}
```

Существующий companion уже содержит другие константы: добавить эти две в него, второй companion не создавать. Run Step 1: Expected все landing/dialogue/Activity tests PASS; budget и stuck tests остаются зелёными.

- [ ] **Step 3: Добавить failing MARKET и quantity tests**

В `DemoSnapshots.kt` добавить параметр `facilityId: String = "earth_bar"` в `demoFacilityLocation` и factory `RenderMarket` с offers. В `DemoScenarioTest.kt` добавить success test:

```kotlin
@Test
fun `market buys first affordable module and proves credits and ownership changes`() {
    val transport = ScriptedTransport(
        initialSnapshot = demoSnapshot(
            location = demoFacilityLocation("earth_bar"),
            interaction = RenderInteraction(credits = 500),
        ),
        snapshots = mutableListOf(
            demoSnapshot(
                sequence = 2,
                location = RenderLocation(kind = RenderLocationKind.PLANET, planetId = "earth"),
            ),
            demoSnapshot(
                sequence = 3,
                location = demoFacilityLocation("earth_market"),
                interaction = RenderInteraction(
                    credits = 500,
                    market = RenderMarket(
                        listOf(RenderMarketOffer("laser_mk1", "MODULE", 100, 0, canBuy = true)),
                    ),
                ),
            ),
            demoSnapshot(
                sequence = 4,
                location = demoFacilityLocation("earth_market"),
                interaction = RenderInteraction(
                    credits = 400,
                    market = RenderMarket(
                        listOf(RenderMarketOffer("laser_mk1", "MODULE", 100, 1, canBuy = true)),
                    ),
                ),
            ),
        ),
    )

    withScenario(transport, "market-success") { it.runMarket() }

    assertEquals(
        listOf(
            RenderCommandKind.LEAVE_FACILITY,
            RenderCommandKind.ENTER_FACILITY,
            RenderCommandKind.BUY_MARKET_ITEM,
        ),
        transport.commands.map { it.kind },
    )
    assertEquals("earth_market", transport.commands[1].targetId)
    assertEquals("laser_mk1", transport.commands[2].targetId)
    assertEquals(1, transport.commands[2].quantity)
    val log = Files.readString(runDir.resolve("market-success/demo.log"))
    assertTrue(log.contains("creditsBefore=500"))
    assertTrue(log.contains("creditsAfter=400"))
    assertTrue(log.contains("ownedBefore=0"))
    assertTrue(log.contains("ownedAfter=1"))
}
```

Повторить fixture без четвёртого snapshot: accepted ack не завершает MARKET, ожидается `DemoException` со `STUCK`. Добавить fixture с `market = RenderMarket(emptyList())`: FAIL до `BUY_MARKET_ITEM`. Расширить `ScriptedTransport` optional `rejectedKinds: Set<RenderCommandKind> = emptySet()`, чтобы rejected BUY давал `accepted = false`, `code = "DOMAIN_REJECTED"`; проверить немедленный FAIL.

В `DemoCommanderTest.kt` проверить, что `call(..., quantity = 1)` сохраняет quantity в отправленном `RenderCommand`; в `DemoJournalTest.kt` проверить JSON field `"quantity":"1"` после добавления `putNotNull("quantity", command.quantity)`.

Run: `./gradlew.bat :demo-bot:test --tests "org.oncraft.demo.bot.DemoScenarioTest" --tests "org.oncraft.demo.bot.DemoCommanderTest" --tests "org.oncraft.demo.bot.DemoJournalTest" --console=plain`
Expected: compilation FAIL на `MARKET`, `runMarket`, quantity либо assertion FAIL до реализации.

- [ ] **Step 4: Реализовать MARKET, quantity и семистадийный run**

Добавить `MARKET` между `ACTIVITY` и `RETURN` в `DemoStage`. Добавить `quantity: Int? = null` в `DemoCommander.call` и передать его в `RenderCommand`; журнал получает `putNotNull("quantity", command.quantity)`.

В `DemoScenario.kt` добавить:

```kotlin
fun run() {
    runFlight()
    runCombat()
    runLanding()
    runDialogue()
    runActivity()
    runMarket()
    runReturn()
}

fun runMarket() {
    commander.call(DemoStage.MARKET, RenderCommandKind.LEAVE_FACILITY)
    waiter.await(DemoStage.MARKET, "PLANET before market", stageTimeout) {
        it.location.kind == RenderLocationKind.PLANET
    }
    commander.call(DemoStage.MARKET, RenderCommandKind.ENTER_FACILITY, targetId = EARTH_MARKET_ID)
    val entered = waiter.await(DemoStage.MARKET, "FACILITY $EARTH_MARKET_ID", stageTimeout) {
        it.location.kind == RenderLocationKind.FACILITY &&
            it.location.facilityId == EARTH_MARKET_ID && it.interaction?.market != null
    }
    val interaction = entered.interaction!!
    val offer = interaction.market!!.offers.firstOrNull {
        it.kind == "MODULE" && it.canBuy && it.price <= interaction.credits
    } ?: fail(DemoStage.MARKET, "No affordable module is available at $EARTH_MARKET_ID")
    val creditsBefore = interaction.credits
    val ownedBefore = offer.ownedCount

    commander.call(
        DemoStage.MARKET,
        RenderCommandKind.BUY_MARKET_ITEM,
        targetId = offer.templateId,
        quantity = 1,
    )
    val bought = waiter.await(DemoStage.MARKET, "confirmed market purchase", stageTimeout) { snapshot ->
        val boughtOffer = snapshot.interaction?.market?.offers
            ?.firstOrNull { it.templateId == offer.templateId }
        snapshot.sequence > entered.sequence &&
            snapshot.interaction?.credits == creditsBefore - offer.price &&
            boughtOffer?.ownedCount == ownedBefore + 1
    }
    journal.transition(
        DemoStage.MARKET,
        "Module purchase confirmed",
        bought.tick,
        fields = mapOf(
            "facilityId" to EARTH_MARKET_ID,
            "templateId" to offer.templateId,
            "price" to offer.price.toString(),
            "creditsBefore" to creditsBefore.toString(),
            "creditsAfter" to bought.interaction?.credits.toString(),
            "ownedBefore" to ownedBefore.toString(),
            "ownedAfter" to (ownedBefore + 1).toString(),
        ),
    )
}
```

Добавить `EARTH_MARKET_ID = "earth_market"` в существующий companion. `runReturn()` остаётся после MARKET и сам делает второй `LEAVE_FACILITY` уже из магазина. Run Step 3: Expected PASS.

- [ ] **Step 5: Реализовать entry point и запустить все unit-тесты сценария**

`DemoBotMain.kt`:

```kotlin
package org.oncraft.demo.bot

import java.nio.file.Path
import kotlin.system.exitProcess

fun main() {
    val runDir = System.getProperty("oncraft.demo.runDir")?.let(Path::of)
        ?: Path.of("build", "demo-bot", "runs", "manual-${System.currentTimeMillis()}")
    val failed = DemoJournal(runDir).use { journal ->
        val result = runCatching {
            RenderClientDemoTransport(configuredPort()).use { transport ->
                DemoScenario(
                    commander = DemoCommander(transport, journal),
                    waiter = SnapshotWaiter(transport, journal),
                    transport = transport,
                    journal = journal,
                ).run()
            }
        }
        result.onSuccess { journal.pass(stages = 7) }
            .onFailure { journal.fail(it) }
        result.isFailure
    }
    if (failed) exitProcess(1)
}

private fun configuredPort(): Int {
    val value = System.getProperty("oncraft.render.port") ?: return 4747
    return value.toIntOrNull()?.takeIf { it in 1..65535 }
        ?: throw IllegalArgumentException("Invalid oncraft.render.port: $value")
}
```

Любое исключение подключения/сценария даёт `FAIL` и ненулевой код; transport закрывается через `use`.

```bash
./gradlew.bat :demo-bot:check --console=plain
```

Expected: `BUILD SUCCESSFUL`, quality gates проходят.

---

### Task 6: `demo.bat`, изоляция процессов и настоящий headless прогон

**Files:**
- Create: `demo.bat`
- Create: `scripts/Start-OnCraftDemo.ps1`

**Interfaces:**
- `demo.bat` возвращает exit code PowerShell launcher.
- Launcher создаёт `build/demo-bot/runs/<timestamp>-<pid>/` и вложенный свежий `saves/`, `bridge.out.log`, `bridge.err.log`; бот добавляет `demo.log` и `events.jsonl`.
- Launcher останавливает только два созданных process tree; он не ищет и не убивает чужие Gradle/Java/game processes.

- [ ] **Step 1: Реализовать launcher по образцу безопасного владения процессами**

`demo.bat`:

```bat
@echo off
setlocal
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Start-OnCraftDemo.ps1"
exit /b %ERRORLEVEL%
```

PowerShell должен:

1. Найти валидный JDK так же, как `Start-OnCraft.ps1`, проверить `gradlew.bat`.
2. Выделить свободный loopback-порт через `TcpListener(IPAddress.Loopback, 0)`, освободить listener до запуска bridge.
3. Создать новый run/save каталог; не очищать `build/demo-bot` целиком и не трогать `<root>/saves`.
4. Запустить скрытый owned process:

```text
gradlew.bat :render-bridge:run --console=plain
  -Doncraft.render.port=<freePort>
  -Doncraft.render.combatStand=true
  -Doncraft.render.timeScale=5.0
  -Doncraft.seed=424242
  -Doncraft.saves.dir=<runDir>/saves
```

Для ускоренного headless demo bridge публикует один итоговый snapshot после непустого tick batch; accepted commands по-прежнему публикуются через `drainCommands`.

5. Дождаться порта максимум 60 секунд, контролируя ранний exit bridge.
6. Запустить `:demo-bot:run` с тем же портом и `-Doncraft.demo.runDir=<runDir>`, дождаться завершения.
7. Напечатать абсолютный путь к журналам и итог; при ошибке включить диагностику из bridge logs.
8. В `finally` остановить bot, затем bridge через `taskkill /PID <ownedPid> /T /F`, только если процесс ещё жив.

Не добавлять `:render-lwjgl:run`, второй TCP readiness client после старта бота или остановку по имени процесса.

- [ ] **Step 2: Сохранить контрольные суммы обычных saves и запустить настоящий demo**

Если `<root>/saves` существует, сначала записать относительные пути и SHA-256 во временный файл вне save-каталога. Затем:

```bash
cmd.exe /c demo.bat
```

Expected: exit code `0`, семь этапов и последний `[PASS]`; ни одного GLFW/OpenGL окна. Если сценарий выявляет настоящую игровую ошибку — сохранить `FAIL` и диагностику, не менять баланс/Activity ради зелёного результата.

- [ ] **Step 3: Проверить журнал и изоляцию**

Прочитать свежие `demo.log` и `events.jsonl`: должны быть движение, выстрел игрока, уменьшение `hullHp` выбранной цели, живой игрок, `PLANET`, `FACILITY earth_bar`, диалог, принятие/шаги/turn-in `corelib`, `FACILITY earth_market`, покупка модуля с credits/ownedCount до/после, `PLANET`, `SPACE`, `PASS`.

Проверить:

- JSONL имеет по одному валидному событию на строку и заканчивается terminal PASS;
- save создан только внутри run directory;
- контрольные суммы обычных saves не изменились;
- owned bridge/bot завершены, выбранный демо-порт закрыт;
- чужие процессы не останавливались.

---

### Task 7: Полная проверка без GPU

**Files:**
- Verify only; исправления только по фактическим ошибкам в затронутых файлах.

- [ ] **Step 1: Узкие и интеграционные JVM-проверки**

```bash
./gradlew.bat :slices-core:test :render-api:check :render-client:check :demo-bot:check :render-bridge:test :render-lwjgl:test --console=plain
```

Expected: `BUILD SUCCESSFUL`. `ExternalCombatE2ETest` и расширенный `ExternalInteractionE2ETest` остаются зелёными; `RENDER_SCHEMA_VERSION` не менялся.

- [ ] **Step 2: Полный check**

```bash
./gradlew.bat check --console=plain
```

Expected: `BUILD SUCCESSFUL`. Не запускать отдельно нативные smoke tasks и не интерпретировать их отсутствие как провал.

- [ ] **Step 3: Финальный diff и чистота ресурсов**

```bash
git diff --check
git status --short
```

Проверить, что:

- изменения ограничены ботом, общим клиентом, market protocol/bridge, seed/property forwarding, launcher и документацией;
- shield HUD и чужой autopilot diff сохранены;
- нет коммита/push;
- нет запущенных demo bridge/bot процессов и видимого renderer;
- в итоговом ответе перечислены фактически выполненные проверки и путь к свежему `demo.log`.
