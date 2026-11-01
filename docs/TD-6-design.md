```markdown
# TD-6c — AppContext → Slices

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `class AppContext` — 0 вхождений в коде; `RootSlices` создан, slices-архитектура работает (7 slice-модулей).

**Статус:** design ready, реализация не начата.
**Оценка:** 2-3 дня (recon + 7 модулей + перенос + верификация).
**Приоритет:** **P0**. Блокирует TD-21 (Activities), TD-22/23 (экономика),
кооп, мод-систему.
**Связано:** TD-6b (QuestCli refactor), TD-21 (Activities), TD-35 (Co-op).

---

## 1. TL;DR

`AppContext` — god object на ~800 строк. Один файл знает про всё:
content, registries, engines, player, sessions, UI. Любая новая система
= +поле + ручная передача. Растёт квадратично. Блокирует всё.

Разбить на **7 slices**, каждый — data class с явными зависимостями.
Каждый slice — **отдельный Gradle-модуль** (иначе правило слоёв — на
честном слове). Зависимости — строго снизу вверх. Компилятор ловит циклы.

Плюс: **философия детерминизма и живого мира** заложена в правила
(§7), чтобы TD-21 и кооп не переделывать.

---

## 2. Проблема

- `AppContext.kt` — ~800 строк, ~40 полей, всё в одном data class.
- Нет enforcement слоёв — `:app` может импортировать всё откуда угодно.
- Тестирование невозможно — чтобы протестировать `CombatSession`,
  надо поднять весь `AppContext`.
- Кооп невозможен — всё в одном графе, нет разделения per-player,
  per-system.
- Мод-система невозможна — ContentSource не отделён от registry.
- LLM-контент невозможен — нет чёткой границы «чистые данные vs логика».
- Hot-reload контента невозможен — registry захвачен в god object.

**Симптомы на практике:**
- Добавить поле → 5 файлов правок.
- Тест `AiProfile` тянет UI.
- Save требует весь AppContext.
- Нельзя вынести сервер отдельно от клиента.

---

## 3. Цель

1. `AppContext.kt` **не существует** к концу TD-6c.
2. Есть **7 slices**, каждый в **своём Gradle-модуле**.
3. Зависимости — **строго снизу вверх**. Компилятор ловит нарушения.
4. `RootSlices.bootstrap(config)` — единственный вход.
5. UI получает `RootSlices` и **читает** его. Не ищет из глубины.
6. Модель готова к: коопу, модам, LLM, hot-reload, LOD.
7. Все правила детерминизма и живого мира **заложены** (не реализованы).

---

## 4. Семь slices

```
7. :slices-root          ← фасад, bootstrap
6. :slices-session       ← sessionLoader, factories, tickers
5. :slices-player        ← PlayerStateStore (фабрика), SettingsStore
4. :slices-domain        ← combat, activity, mission, dialogue engines
3. :slices-registry      ← ModuleRegistry, FactionRegistry, AiProfile, ...
2. :slices-content       ← FileXxxSource, ContentProvider
1. :slices-core          ← EventBus, WorldClock, RNG, Errors, TickConfig
```

**Зависимости (канон):**

```
:slices-root     → session, player, domain, registry, content, core
:slices-session  → player, domain, registry, content, core
:slices-player   → domain, registry, core
:slices-domain   → registry, core
:slices-registry → content, core
:slices-content  → core
:slices-core     → (ничего)
```

**Правило:** модуль N импортирует **только** N-1 и ниже. Компилятор
падает при нарушении.

**Принцип content:** Content — bootstrap-слой. Питает Registry при
загрузке. Runtime слои (Domain, Player) работают через registry, не
через content напрямую. Единственное исключение — SessionSlices
(lazy-load систем при прыжке игрока).

---

## 5. Что такое slice

**Slice — не singleton. Data class.** Передаётся явно. Immutable-граф
**владения** (не граф состояния). Сторы живут **внутри** slices.

### CoreSlices

```kotlin
package org.oncraft.app.slices.core

data class CoreSlices(
    val eventBus: EventBus,
    val worldClock: WorldClock,
    val rng: Random,
    val tickConfig: TickConfig,
) {
    companion object {
        fun load(tickConfig: TickConfig, rng: Random): CoreSlices =
            CoreSlices(
                eventBus = EventBus(),
                worldClock = WorldClock(tickConfig),
                rng = rng,
                tickConfig = tickConfig,
            )
    }
}
```

**Не знает про AppConfig.** Принимает примитивы. Это правило —
Core лист.

### ContentSlices

```kotlin
package org.oncraft.app.slices.content

data class ContentSlices(
    val moduleSource: FileModuleSource,
    val factionSource: FileFactionSource,
    val blueprintSource: FileBlueprintSource,
    val templateSource: FileTemplateSource,
    val missionSource: FileMissionSource,
    val dialogueSource: FileDialogueSource,
    val aiProfileSource: FileAiProfileSource,
    val systemSource: FileSystemMapSource,
    val assetSource: FileAssetDefaultsSource,
    val provider: ContentProvider,
) {
    companion object {
        fun load(config: AppConfig, core: CoreSlices): ContentSlices { ... }
    }
}
```

### RegistrySlices

```kotlin
package org.oncraft.app.slices.registry

data class RegistrySlices(
    val module: ModuleRegistry,
    val faction: FactionRegistry,
    val blueprint: BlueprintRegistry,
    val template: TemplateRegistry,
    val mission: MissionRegistry,
    val dialogue: DialogueRegistry,
    val aiProfile: AiProfileRegistry,
    val asset: AssetRegistry,
    // val activity: ActivityRegistry,   ← TD-21
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
        ): RegistrySlices { ... }
    }
}
```

**Единственный slice, который берёт content** — он bootstrap.

### DomainSlices

```kotlin
package org.oncraft.app.slices.domain

data class DomainSlices(
    val combatEngine: CombatEngine,
    val missionEngine: MissionEngine,
    val dialogueEngine: DialogueEngine,
    val questEngine: QuestEngine,
    val weaponResolver: WeaponResolver,
    val combatScheduler: CombatScheduler,   // ← заглушка SINGLE_ONLY
    // val activityEngine: ActivityEngine,  ← TD-21
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            registry: RegistrySlices,
        ): DomainSlices { ... }
    }
}
```

**Domain НЕ знает про content.** Работает через registry. Detekt: no
imports of `ui-desktop`, `compose`, `androidx.compose`.

### PlayerSlices

```kotlin
package org.oncraft.app.slices.player

/**
 * PlayerSlices — фабрика сторов. Stateless. НЕ владеет состоянием.
 * Сторы принадлежат PlayerSession (в :slices-session).
 */
data class PlayerSlices(
    val playerFactory: PlayerStateFactory,
    val settingsStore: SettingsStore,
    val saveLoader: SaveLoader,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            registry: RegistrySlices,
            domain: DomainSlices,
        ): PlayerSlices { ... }
    }
}
```

**Ключевое:** `PlayerSlices` **не держит** `PlayerState` в поле.
Держит **фабрику**. Иначе все игроки сервера — в одном графе.

### SessionSlices

```kotlin
package org.oncraft.app.slices.session

data class SessionSlices(
    // Всегда в памяти
    val systemStates: SystemStateStore,
    val aggregateTicker: AggregateTicker,         // MVP: NOOP
    val playerSessions: MutableMap<PlayerId, PlayerSession>,

    // Фабрики
    val runtimeFactory: SystemRuntimeFactory,     // MVP: ROUND_TRIP_NOOP
    val playerSessionFactory: PlayerSessionFactory,

    // Lazy-load систем
    val content: ContentSlices,                   // ← единственное runtime-исключение

    // Спавн NPC
    val systemSpawner: SystemSpawner,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            content: ContentSlices,
            registry: RegistrySlices,
            domain: DomainSlices,
            player: PlayerSlices,
        ): SessionSlices { ... }
    }
}
```

**Три уровня владения:**
- `systemStates` — всегда (persistent, агрегат).
- `playerSessions` — transient (по одной на игрока, MVP — одна).
- `runtimeFactory` — фабрика (runtime не хранится, спавнится).

### RootSlices

```kotlin
package org.oncraft.app.slices.root

data class RootSlices(
    val core: CoreSlices,
    val content: ContentSlices,
    val registry: RegistrySlices,
    val domain: DomainSlices,
    val player: PlayerSlices,
    val session: SessionSlices,
) {
    companion object {
        fun bootstrap(config: AppConfig): RootSlices {
            val core = CoreSlices.load(config.tickConfig, config.rng)
            val content = ContentSlices.load(config, core)
            val registry = RegistrySlices.load(config, core, content)
            val domain = DomainSlices.load(config, core, registry)
            val player = PlayerSlices.load(config, core, registry, domain)
            val session = SessionSlices.load(
                config, core, content, registry, domain, player
            )
            return RootSlices(core, content, registry, domain, player, session)
        }
    }
}
```

**`RootSlices.bootstrap()`** — единственная точка входа. UI в `Main.kt`
вызывает один раз, хранит, читает.

---

## 6. Mutable state ownership

Ключевой документ — `docs/slices-state-ownership.md`. Определяет, **кто
владеет каким состоянием**.

| Слой | Что | Владеет кто |
|---|---|---|
| `SystemState` | агрегат (числа) | `SystemStateStore` в `SessionSlices`. Всегда в памяти. |
| `SystemRuntime` | корабли, бой | Не хранится. Спавнится `SystemRuntimeFactory`. |
| `PlayerSession` | view игрока | `SessionSlices.playerSessions` map. Transient. |
| `PlayerStateStore` | save игрока | Создаётся `PlayerStateFactory`, владеет `PlayerSession`. |
| `AggregateTicker` | мир без игрока | `SessionSlices`. Подписан на `WorldClock`. |
| `CombatSession` | активный бой | `SystemRuntime`. Не сохраняется напрямую — см. replay. |

**Границы:**
- `PlayerSlices` — **фабрика**, без стейта.
- `SessionSlices` — **владелец** runtime сторов.
- Disconnect игрока → `PlayerSession.close()` → `save()`, release.

**Две сессии на одном процессе:** не шарятся. Per-process = per-shard.

---

## 7. Правила (закладываем фундамент)

Правила, обязательные для TD-6c и всей дальнейшей архитектуры. Многие —
не для реализации сейчас, а для **правильной формы** заглушек.

### 7.1 Слои

1. Slice — **не singleton**. Только data class.
2. Зависимости — **строго снизу вверх**. Отдельные Gradle-модули
   (иначе не ловится).
3. `bootstrap()` — **один раз**.
4. Slice = **граф владения**, не граф состояния. Сторы внутри.
5. Domain **не знает** UI.
6. Core — только базовое. **Без AppConfig**.
7. **Никаких** `getInstance`/`findService`/service-locator.
8. Коммит **по slice'у**, не один большой.
9. **Content — только bootstrap и lazy-load систем.** Runtime слои
   (Domain, Player) работают через registry.

### 7.2 Живой мир (заглушки сейчас)

10. **Четыре уровня:** Content / SystemState (агрегат) / SystemRuntime
    (per-system) / PlayerSession (view).
11. `SystemState` содержит `seed` + `lastSimulatedTick` — **сегодня**,
    в TD-6c. Поле стоит ноль, спасает месяц.
12. Активна система с игроком (runtime). Пустые — агрегат.
13. `expand(aggregate, seed, tick) → Runtime` — **чистая функция**.
14. `compress(runtime) → aggregate` — правило маппинга **явное**.
15. Catch-up — **closed-form** функция, не цикл по тикам.
16. Aggregate **заморожен**, пока игрок в системе.
17. Действия игрока → aggregate через `compress()`.
18. Combat = **ходы** (3 сек = 90 тиков). Aggregate tick = 30 сек
    **реального** времени. Ритмы не подгонять.
19. **NPC vs NPC без игрока** — closed-form от (aggregate, seed, elapsed).

### 7.3 Ходы и кооп

20. Время: **1 час игрового = 3 сек реала (бой) / 120 сек реала (мир)**.
21. Время идёт **только** в RESOLVING. PLANNING = 0 игрового.
22. **Ready / Force-continue / Auto-continue** — три механизма.
    Default: ждём Ready всех. Force — ручное хоста. Auto — настройка лобби.
23. `OrderQueue.seal()` — хост вызывает. Без таймаута.
24. **Planning без таймаута.** §7.13.5 не меняется.

### 7.4 Replay

25. `CombatSession` сохраняется через **replay log**:
    `initialState + seed + orders[] + currentTurn`.
26. AI orders **не пишутся** — детерминированы от seed.
27. Replay log **живёт в SystemState**, не в player save.
    Игроки держат `combatId`.
28. **`engineVersion`** в replay log. При несовпадении — миграция или
    отказ.
29. Активный бой с игроком — `currentTurn` **заморожен**.
    NPC vs NPC — идёт на aggregate.
30. Replay log версионируется (`replayVersion: Int`).
31. Кап: 500 ходов → snapshot + новый log.

### 7.5 Детерминизм (финальная форма)

**Скалярные позиции → scaled int (Int в микронах).**
**Рендер/UI — Float разрешён.**

**7.5.1 Таблицы Math.** `sin/cos/tan/atan2` → precomputed
table (1024) + linear interp. `content/math/sin_table.bin`,
версионируется. Одинакова у хоста и клиента.

**7.5.2 Запреты в combat/AI/flight.** `Math.sin/cos/tan/atan2/exp/log/pow`
запрещены. `Math.sqrt` — разрешён. `+ - * /` — strictfp default Java 17.

**7.5.3 Ordering determinism.** Combat hot path — только
`LinkedHashMap` или сортировка по `shipId`. `HashMap`, `HashSet`,
`parallelStream` — запрещены. Detekt-правило.

**7.5.4 Tie-break.** При равной инициативе — `compareBy(initiative, shipId)`.
Никогда natural order, никогда «порядок добавления».

**7.5.5 Per-entity RNG.** `rng(entity) = Random(combatSeed xor hash(entityId))`.
Общий Random на бой — запрещён.

**7.5.6 Координатный диапазон.** Max |coordinate| в scaled int —
объявить явно (1e7). `dx, dy, dx*dx, dy*dy` — **Long**. Runtime assert
в debug.

**7.5.7 Timing/IO ban.** `System.nanoTime/currentTimeMillis/Instant.now`,
File/Network IO — запрещены в combat/AI/flight. Detekt-правило.

**7.5.8 Геймплей — tick-driven.** Всё, что влияет на состояние боя
или мира — только через `WorldClock.tick()`/`SystemSession.tick()`.
**UI НЕ пишет в mechanic. UI читает mechanic, пишет только в animation.**
Mechanic driver = мир. Animation driver = UI (`LaunchedEffect`, `delay`).

### 7.6 Anti-patterns

- ❌ `RootSlices.session` как инстанс → **всегда factory**.
- ❌ `PlayerSlices` как владелец `PlayerState` → **фабрика**.
- ❌ `EXPAND_ONLY` без `compress` → **ROUND_TRIP_NOOP**.
- ❌ Общий `Random` на бой → **per-entity RNG**.
- ❌ `HashMap` в combat hot path → **LinkedHashMap/sorted**.
- ❌ `Math.sin` в `AIPilot` → **precomputed table**.
- ❌ `LaunchedEffect { delay(33); mechanic += 1 }` → **tick-driven**.
- ❌ Числа `Float` в combat path без scaled → **scaled int**.
- ❌ `Int × Int` для `dx*dx` при scaled координатах → **Long**.

---

## 8. Заглушки (MVP)

Все заглушки **компилируются, вызываются, ничего не делают**. Не dead code.

```kotlin
// :slices-session
interface AggregateTicker {
    fun tick(elapsedTicks: Long)
    companion object {
        val NOOP = object : AggregateTicker {
            override fun tick(elapsedTicks: Long) = Unit
        }
    }
}

interface SystemRuntimeFactory {
    fun expand(systemId: String, seed: Long, tick: Long): SystemRuntime
    fun compress(runtime: SystemRuntime): SystemState
    companion object {
        val ROUND_TRIP_NOOP = object : SystemRuntimeFactory {
            override fun expand(systemId: String, seed: Long, tick: Long) =
                SystemRuntime.noop(systemId)
            override fun compress(runtime: SystemRuntime) =
                SystemState.EMPTY
        }
    }
}

// :slices-domain
interface CombatScheduler {
    fun schedule(systemId: String, participants: List<ShipId>): CombatSession
    companion object {
        val SINGLE_ONLY = object : CombatScheduler {
            // одна сессия на систему
        }
    }
}

// :slices-session
class OrderQueue {
    var accepting: Boolean = true
    fun submit(order: Order): Boolean = accepting
    fun seal() { accepting = false }
}
```

**Контракт неизменен при наполнении формул.** Сейчас — единицы.
Потом — реальная логика. Форма не меняется.

---

## 9. Порядок работы

### Шаг 0 — модули (30 мин)

Создать 7 пустых Gradle-модулей + `settings.gradle.kts`. Никакого кода.
Проверить: `./gradlew :slices-core:compileKotlin` собирается.

### Шаг 0.5 — `docs/slices-state-ownership.md` (30 мин)

**33 вопроса** (см. §6 и §7). Ответить письменно. Документ — канон.
Без него — не начинать.

### Шаг 0.75 — recon `AppContext.kt` (5 мин)

```powershell
Get-Content app/src/main/kotlin/org/oncraft/app/AppContext.kt |
  Select-String "^\s+(val|var) "
```

Полный список полей. Разложить по 7 slices.

### Шаг 1 — `:slices-core` (1 час)

Data class + `load()`. `AppContext` пока остаётся, делегирует.
Коммит: `feat(td-6c): slices-core scaffold`.

### Шаг 2 — `:slices-content` (2-3 часа)

Все `FileXxxSource` переносятся сюда. `ContentProvider` интерфейс.
Коммит: `feat(td-6c): slices-content`.

### Шаг 3 — `:slices-registry` (2-3 часа)

Все registry. `load(config, core, content)`. Коммит.

### Шаг 4 — `:slices-domain` (2-3 часа)

Engines. Detekt: no UI imports. `CombatScheduler.SINGLE_ONLY`.
Коммит.

### Шаг 5 — `:slices-player` (2 часа)

`PlayerStateFactory` (createStore). `SettingsStore`. `SaveLoader`.
**Фабрика, не владелец.**
Коммит.

### Шаг 6 — `:slices-session` (3-4 часа)

`SystemStateStore`, `AggregateTicker.NOOP`,
`SystemRuntimeFactory.ROUND_TRIP_NOOP`,
`PlayerSessionFactory`, `SystemSpawner`.
Коммит.

### Шаг 7 — `:slices-root` + рефакторинг `Main.kt` (2-3 часа)

`RootSlices.bootstrap(config)`. `AppContext.kt` **удаляется**.
UI получает `RootSlices`.
Коммит: `feat(td-6c): slices-root, AppContext removed`.

### Шаг 8 — Detekt-правила (1-2 часа)

- Слои: import check.
- Combat/AI: `Math.sin/cos/tan/atan2`, `HashMap`, `System.nanoTime`.
- Domain: no UI imports.

Коммит: `chore(td-6c): detekt layer/determinism rules`.

### Шаг 9 — верификация (1-2 часа)

- `:app:compileKotlin` — собирается.
- `:ui-desktop:run` — игра запускается.
- Бой работает.
- Save/load работает.
- Все 4 слоя в detekt — чистые.
- Тесты — без UI.

**Итого: 2-3 дня.**

---

## 10. Что НЕ делать

- ❌ Не переписывать логику по ходу. Только перенос.
- ❌ Не оптимизировать. «Переехало» = успех.
- ❌ Не добавлять фичи. Только slices.
- ❌ Не трогать `:ui-desktop` больше, чем нужно для компиляции.
- ❌ Не делать 4 модуля вместо 7 («промежуточный» вариант — теряет
  enforcement).
- ❌ Не начинать перенос в один модуль — Gradle-разбивка **до** кода.
- ❌ Не делать `RootSlices.session` инстансом.
- ❌ Не делать `PlayerSlices` владельцем стора.
- ❌ Не реализовывать replay, LOD, RNG-streams сейчас. Только заглушки
  + правила в документе.

---

## 11. Что даёт на выходе

**День 1:** архитектура разбита, форма готова.

**День 2-7 (TD-21):** Activities вставляются в готовые slices.

**День 8-10 (экономика):** вставляется.

**Месяц 1-2 (кооп):** `SessionSlices` выносится в отдельный процесс.
Тот же код.

**Месяц 3-4 (моды):** `ContentSlices` + `ContentProvider.Server`.
Тот же код.

**Год 1+ (sharded):** `SessionSlices` × N серверов. Тот же код.

**Replay, LOD, RNG-streams** — включаются в готовые интерфейсы.
Никаких переделок.

---

## 12. Открытые вопросы (для следующей сессии, не сейчас)

- **Fixed-point vs scaled int.** Решено: scaled int. Миграция
  перед коопом.
- **Replay кап.** 500 ходов? 1000? Открыто.
- **N CombatSession в одной системе.** MVP: одна. Multi-session —
  TD позже.
- **ActivityRegistry.** Поле-заглушка в `RegistrySlices`. TD-21.
- **`SystemState.aggregate` структура.** 5-7 полей. Уточнить в TD-21.
- **`SystemRegistry` vs lazy-load.** Альтернатива content в SessionSlices.
  Рефакторинг в TD-XX, не сейчас.

---

## 13. Ссылки

- `docs/slices-state-ownership.md` — 33 вопроса + ответы.
- `docs/TD-21-activities-design.md` — следующий блок.
- AI_CONTEXT §17-§18 — общая картина.
- AI_CONTEXT §7.13 — сетевой контракт.

---

*TD-6c — фундамент. Всё остальное строится на нём.*
```

---

**Промт для GigaCode:**

```
TASK: Создать docs/TD-6c-appcontext-slices.md с содержимым выше.

СОЗДАЙ файл docs/TD-6c-appcontext-slices.md.
Скопируй содержимое из последнего сообщения пользователя — целиком,
без изменений.
Сохрани в UTF-8.
НЕ коммитить.
НЕ трогать другие файлы.

ПРОВЕРКА:
    Test-Path docs/TD-6c-appcontext-slices.md
    Get-Content docs/TD-6c-appcontext-slices.md | Select-String "TD-6c — AppContext"
    Ожидаемо: True + строка найдена.
```

Файл готов. Сохрани, отдохни. Утром — шаг 0 (модули).