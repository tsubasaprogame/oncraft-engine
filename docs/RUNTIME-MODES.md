# Runtime modes (`:mode-runtime`)

Статус: новый аддитивный модуль, 2026-12-10. Не меняет рендерер, render contract,
`GameLoop`, slices или существующие deterministic loops.

`:mode-runtime` — слой области видимости для режимов игры. Он позволяет держать
несколько симуляций в одном процессе так, чтобы ECS, подписки на события и
публикация render snapshot были привязаны к конкретному режиму, а не к процессу
целиком. Типовой пример:

```text
SHOOTER       active    FULL render + tickEveryTicks=1 + полный ECS
POCKET_WORLD  background HEADLESS, backgroundTickEveryTicks=10, без render snapshot
```

Активный режим получает полный ECS и рендер. Фоновый pocket-world продолжает
детерминированно тикать в headless-режиме с пониженной частотой и не публикует
render snapshot. Это снижает нагрузку на рендер и связность event bus без
изменения доменных правил и формата сохранений.

## 1. Модуль и границы

```kotlin
dependencies {
    api(project(":core"))
    api(project(":ecs-core"))
    api(project(":event"))
    api(project(":engine-core"))
}
```

Пакет — `org.oncraft.runtime.mode`. Модуль не зависит от Compose, LWJGL, Rust,
render-api, network, slices, save или audio. Он не содержит потоков, таймеров,
wall clock и глобального реестра режимов.

## 2. Модель

### `RuntimeModeId(name)`

Стабильный id режима. Сравнение и сортировка — по точному `name`. Пустое имя и
имя с ведущими/замыкающими пробелами отклоняются с
`ModeErrorCode.INVALID_MODE_ID`.

### `RenderPolicy`

Политика — это **gate для публикации render snapshot**, а не GPU-функция.
Рендерер и versioned render contract не меняются.

| Policy | Тик ECS | Публикация render snapshot |
|---|---|---|
| `FULL` | по cadence режима | каждый host tick, на котором режим active и шагнул |
| `THROTTLED` | по cadence режима | только при `tick % renderEveryTicks == 0` |
| `HEADLESS` | по cadence режима | никогда |
| `PAUSED` | никогда | никогда |

`THROTTLED` использует `RuntimeModeConfig.renderEveryTicks` (по умолчанию `4`):
публикуемыми считаются тики `0, 4, 8, ...`. Тик — это детерминированный счётчик
хоста, а не время.

### `RuntimeModeConfig`

```kotlin
data class RuntimeModeConfig(
    val id: RuntimeModeId,
    val tickEveryTicks: Int = 1,
    val backgroundTickEveryTicks: Int? = null,
    val ecsEnabled: Boolean = true,
    val renderPolicy: RenderPolicy = FULL,
    val maxSubscriptions: Int = 64,
    val renderEveryTicks: Int = 4,
)
```

- `tickEveryTicks >= 1` — cadence активного режима.
- `backgroundTickEveryTicks == null` означает «не симулировать в фоне»;
  значение `>= 1` задаёт отдельную cadence фонового режима.
- `maxSubscriptions >= 1` — лимит одновременно активных подписок режима.
- `renderEveryTicks >= 1` используется только `THROTTLED`.
- Все значения проверяются в конструкторе; ошибка —
  `ModeErrorCode.INVALID_CONFIG`.

Cadence задаётся только в тиках. Wall clock, `System.nanoTime`, `Instant.now` и
elapsed-time accumulator в модуле отсутствуют.

### `ModeStepReport`

```kotlin
data class ModeStepReport(
    val tick: Long,
    val activeMode: RuntimeModeId?,
    val ticksRun: Int,
    val renderAllowed: Boolean,
    val results: List<ModeTickResult>,
    val eventCounts: Map<RuntimeModeId, Int>,
)
```

- `results` — по одному `ModeTickResult` на зарегистрированный режим, **sorted by
  id**.
- `ticksRun` — сколько режимов реально продвинулось на этом host tick.
- `renderAllowed` — истинно только если активный режим шагнул на этом тике и
  его policy разрешает публикацию. `canPublish`/`renderPlan` используют то же
  правило: режим должен продвинуться на запрошенном тике.
- `eventCounts` — delta принятых scoped-публикаций за шаг; содержит только
  режимы с положительным значением, отсортированные по id.

`ModeTickResult` содержит `role`, `ticked`, `ecsTicked`, `systemsRun`,
`appliedCommands`, `renderAllowed` и `eventsPublished`.

## 3. `ModeRuntime`

Каждый режим владеет своим состоянием.

- При `ecsEnabled = true` создаются отдельные `EcsWorld`, `EcsSchedule` и
  `EcsRunner`; `world`, `schedule`, `runner` доступны как nullable-свойства.
  Глобального ECS нет.
- Системы добавляются через `addSystem(...)` до первого `tick`; после первого
  шага `EcsSchedule` замораживается, как и в `:ecs-core`.
- `tick(tick)` запускает ECS только если cadence текущей роли due. Активный
  режим использует `tickEveryTicks`, фоновый — `backgroundTickEveryTicks`.
  `SUSPENDED` и `PAUSED` не тикают.
- Граница применения структурных изменений — ровно один `EcsRunner.step`:
  системы выполняются в порядке регистрации, затем команды применяются один раз.
- Первый тик после регистрации, активации или resume выполняется сразу; это
  сброс cadence, а не ECS-состояния. Понижение active → background сохраняет
  прежнюю точку отсчёта cadence.
- `stats()` возвращает `ModeRuntimeStats`: роль, cadence, policy, ECS snapshot,
  число шагов, подписки и число опубликованных событий.

Смена роли не пересоздаёт мир и не сбрасывает компоненты, entity id, свободные
слоты или generation. ECS-состояние режима переживает `activate`/`suspend`/
`resume`, пока режим не удалён.

## 4. `ModeHost`

```kotlin
val host = ModeHost(eventBus)
val shooter = host.register(
    RuntimeModeConfig(RuntimeModeId("SHOOTER")),
    activate = true,
) { mode ->
    mode.addSystem("movement") { frame -> /* ... */ }
}
host.register(
    RuntimeModeConfig(
        id = RuntimeModeId("POCKET_WORLD"),
        backgroundTickEveryTicks = 10,
        renderPolicy = RenderPolicy.HEADLESS,
    ),
)

val report = host.step(tick)
if (host.canPublish(RuntimeModeId("SHOOTER"))) {
    // отправить RenderSnapshot в bridge
}
```

Зарегистрированные режимы и suspended-множество хранятся в `TreeMap`, поэтому
`modes()`, `results` и `stats()` всегда отсортированы по id независимо от
порядка регистрации.

### Жизненный цикл

- `register(config, activate)` создаёт режим и выполняет `configure` до первого
  тика. Первый режим не активируется неявно, если `activate = false`.
- `activate(id)` делает режим активным; предыдущий активный становится
  background и сохраняет ECS-состояние.
- `suspend(id)` полностью исключает режим из симуляции. Если суспендирован
  активный режим, active slot очищается.
- `resume(id)` возвращает режим. Если он был активным до суспензии и active slot
  свободен, режим снова активен; иначе он становится background.
- `remove(id)` закрывает режим, снимает все его подписки и удаляет состояние.
  Другой режим не повышается автоматически.
- `step(tick)` требует неубывающего tick (`INVALID_TICK`), не читает часы и не
  запускает скрытых потоков.

### Render gating

```kotlin
host.canPublish(id)          // по последнему tick
host.canPublish(id, tick)    // явный tick
host.renderPlan()            // RenderPlan для последнего tick
host.renderPlan(tick)        // RenderPlan для явного tick
```

`RenderPlan.publications` содержит не более одного id — активный режим, если он
продвинулся на этом тике и политика разрешает публикацию. Background, `HEADLESS`,
`PAUSED`, suspended, пропустившие cadence и незарегистрированные режимы не
публикуют render snapshot. `THROTTLED` публикует только на своей cadence. Это
только gate: рендерер, bridge и `RenderSnapshot` не меняются.

## 5. Event bus и подписки

`ModeHost` не перехватывает глобальный `EventBus` и не вызывает глобальный
`clear()`. Каждый режим получает `ModeEventScope`:

- у режима есть собственный локальный `InMemoryEventBus` для подписок,
  зарегистрированных через `ModeRuntime.subscribe(...)`;
- при `ModeEventScope.publish(event)` событие доставляется локальным
  подписчикам режима и затем, если режим active, в глобальный bus;
- события другого режима не попадают в локальный bus этого режима;
- background, suspended, `PAUSED` и закрытый режим не публикует scoped-события:
  возвращается `Result.Failure(ModeException(MODE_INACTIVE))`;
- `ModeSubscription.close()` снимает ровно одну подписку; `ModeRuntime.close()`
  снимает все подписки и закрывает локальный bus;
- лимит `maxSubscriptions` действует на режим, а не на процесс;
- `subscriptionCount()` и `stats()` дают диагностику без глобального состояния.

Итоговое правило доставки:

```text
mode-scoped event -> local subscribers of the publishing mode
                  -> global EventBus subscribers (when the mode is active)
global EventBus event -> global subscribers only
```

Это осознанная граница: bus остаётся инфраструктурой, а не местом хранения
геймплейного состояния. Не регистрируйте глобальные listeners на каждом кадре и
не публикуйте per-frame события в общий bus. Состояние, которое должно пережить
смену режима, принадлежит ECS-миру режима или session/слою, а не подписке.

## 6. Engine plugin

`ModeRuntimePlugin` — опциональная обвязка:

```kotlin
val plugin = ModeRuntimePlugin(id = "game.modes") {
    register(RuntimeModeConfig(RuntimeModeId("SHOOTER")), activate = true)
    register(
        RuntimeModeConfig(
            id = RuntimeModeId("POCKET_WORLD"),
            backgroundTickEveryTicks = 10,
            renderPolicy = RenderPolicy.HEADLESS,
        ),
    )
}

val app = EngineApp.builder().addPlugin(plugin).build()
val host = app.service<ModeHost>()
```

Плагин:

- создаёт `ModeHost`, применяет `configure`, публикует host как typed service;
- регистрирует один `Phase.Simulation` system с id `<pluginId>.simulation`,
  который вызывает `host.step(frame.tick)`;
- по умолчанию владеет собственным `InMemoryEventBus`, поэтому два приложения не
  делят подписчиков; можно передать bus явно;
- не создаёт скрытых потоков, timers или глобального состояния.

## 7. Связь со slices и GameLoop

Модуль аддитивен и пока не встроен в `RootSlices`, `SystemSession`, `FlightSession`
или `GameLoop`. Он не заменяет slices и не меняет их bootstrap. Хост, который уже
владеет тиком (например, headless GameLoop или собственная сессия), может вызвать
`ModeHost.step(tick)` на границе тика и использовать `renderPlan()` перед
публикацией snapshot. Интеграция в существующий цикл — отдельное решение и
отдельное изменение; текущий модуль не меняет поведение существующих модулей.

## 8. Ограничения и non-goals

- Нет потоков, таймеров, wall clock, coroutine dispatcher и фонового scheduler.
- Нет глобального ECS, глобального mode registry и автоматического сохранения
  ECS-мира режима.
- Нет renderer/GPU изменений; `RenderPolicy` — только gate публикации.
- Нет автоматической миграции состояния между режимами и нет save-секции.
- `ModeHost` не переписывает глобальный event bus и не тегирует `GameEvent`
  полем mode; изоляция обеспечивается владением локальным bus.
- `THROTTLED` управляет только публикацией snapshot, а не частотой ECS.
- Нет production multiplayer, NAT, auth или dedicated server.
- Модуль не входит в bootstrap slices и не влияет на deterministic loops, пока
  его явно не подключили.

## 9. Проверка

```powershell
.\gradlew.bat :mode-runtime:test :mode-runtime:check --console=plain
.\gradlew.bat :ecs-core:test :event:test :engine-core:test --console=plain
```

Тесты покрывают:

- две роли одновременно: active shooter с FULL ECS/рендером и background
  pocket-world с HEADLESS и пониженной cadence;
- изоляцию ECS-миров и сохранение состояния при переключении;
- render gate для `FULL`, `THROTTLED`, `HEADLESS`, `PAUSED`;
- suspend/resume/remove и отсутствие утечек подписок;
- scoped-доставку событий, отсутствие cross-mode доставки и явных глобальных
  подписчиков;
- детерминированные step reports, сортировку и стабильные stats;
- duplicate/invalid configs, unknown modes, non-decreasing tick;
- plugin service wiring и `Phase.Simulation` system;
- интеграционный сценарий «pocket-world ECS инкрементится, пока shooter
  рендерит».
