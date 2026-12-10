# ECS core (`:ecs-core`)

Статус: новый аддитивный модуль, 2026-12-10. Не заменяет slices, `FlightSession`
или доменные движки. Это детерминированный фундамент для любых жанров: RPG,
RTS, roguelike, sandbox, space sim, racing helpers.

Модуль зависит от `:core` и `:engine-core`, сам использует только Kotlin/JVM и
стандартную библиотеку. В нём нет Compose, LWJGL, Jackson, reflection-DI,
сериализации, параллельных систем и скрытого глобального реестра.

## 1. Сущности

`EntityId(index, generation)` — value-объект:

- `index` — слот в мире, `generation` — поколение слота;
- порядок сравнения: сначала `index`, затем `generation`;
- `toString()` — `EntityId(3:1)`.

`EcsWorld`:

| Метод | Семантика |
|---|---|
| `create(): EntityId` | свободный слот с наименьшим индексом; если свободных нет — новый индекс в конце |
| `destroy(EntityId): Boolean` | `false` для мёртвого/устаревшего handle; при успехе очищает компоненты, увеличивает generation и возвращает слот в free set |
| `isAlive(EntityId): Boolean` | проверяет и индекс, и generation |
| `aliveCount` | число живых сущностей |
| `entities(): List<EntityId>` | отсортированный отсоединённый snapshot всех живых сущностей |

Индексы выдаются последовательно с нуля. Освобождённые индексы хранятся в
`TreeSet`, поэтому переиспользование всегда идёт «наименьший свободный».
При переиспользовании generation увеличивается, старый handle отвергается и
не может прочитать или изменить нового occupant-а.

## 2. Компоненты

`ComponentKey<T : Any>` — value-ключ из типа и необязательного qualifier:

```kotlin
val position = ComponentKey.of<Position>()
val uiPosition = ComponentKey.named<Position>("ui")
val explicit = ComponentKey.of(Position::class)
```

JVM-стирание generic-ов действует так же, как в `ServiceKey`: `List<Ship>` и
`List<Station>` имеют один `KClass`. Для них нужен `named(...)`. Пустой
qualifier запрещён (`INVALID_COMPONENT`). Два ключа с одинаковыми типом и
qualifier-ом — один и тот же слот, поэтому «зарегистрировать ключ дважды»
невозможно.

API мира:

```kotlin
world.add(entity, position, Position(1, 2)) // add или replace
world.get(entity, position)                  // T?
world.require(entity, position)              // T или MISSING_COMPONENT
world.remove(entity, position)               // старый T? или null
world.has(entity, position)                  // Boolean
world.componentCount(position)               // Int
```

Хранение — отдельный `TreeMap<entityIndex, value>` на каждый ключ. Итерация
по компонентам идёт по возрастанию индекса и не зависит от hash-order.
Реестр ключей — `LinkedHashMap` (порядок первого использования), но он не
используется для порядка выдачи сущностей. Добавление существующего ключа
заменяет значение и не увеличивает `componentCount`.

Стабильные коды `EcsException`:

| Код | Когда возникает |
|---|---|
| `DEAD_ENTITY` | handle мёртвый или устаревший; add/get/has/remove/require и команды на мёртвой сущности |
| `MISSING_COMPONENT` | `require` на живой сущности без компонента |
| `INVALID_COMPONENT` | runtime-тип компонента не совпал с ключом; пустой qualifier |
| `INVALID_QUERY` | пустой `include` |
| `INVALID_SYSTEM` | пустой id системы; регистрация после заморозки расписания |
| `DUPLICATE_SYSTEM` | повторный id в одном `EcsSchedule` |
| `INVALID_COMMAND` | буфер команд привязан к другому миру |
| `INVALID_ENTITY` | внутренне несогласованный reservation/handle |

Ветвиться нужно по `EcsException.code`, а не по тексту сообщения.

## 3. Запросы

```kotlin
val ids = world.query(
    include = setOf(position, velocity),
    exclude = setOf(deadTag),
)

world.forEach(setOf(position)) { entity ->
    world.add(entity, position, Position(1, 2))
}
```

- `include` обязателен. Пустой набор — `INVALID_QUERY`; для полного обхода есть
  явный `world.entities()`.
- Результат — отсортированный snapshot (`EntityId` по index/generation).
- Если ключ есть и в `include`, и в `exclude`, побеждает `exclude`.
- Обход начинается с самого маленького component storage среди `include`,
  поэтому типичный запрос пропорционален меньшему набору, а не всему миру.
- `forEach` сначала снимает snapshot, затем вызывает callback. Добавление и
  удаление компонентов внутри callback безопасно и не меняет текущий обход.
  Сущность, уничтоженная напрямую до своей очереди, пропускается.
- `forEach` не является транзакцией: изменения видны сразу; это snapshot
  только по списку entity id.

## 4. Команды и граница применения

`EcsCommands` — FIFO-буфер, привязанный к одному `EcsWorld`:

```kotlin
val commands = world.commands()
val enemy = commands.spawn()
commands.add(enemy, position, Position(0, 0))
commands.add(enemy, health, Health(10))
commands.destroy(oldEnemy)

world.flush(commands) // или commands.apply()
```

- `spawn()` сразу резервирует финальный `EntityId` и ставит create-команду в
  очередь. Handle можно использовать в последующих командах того же буфера.
  До flush `world.isAlive(id)` возвращает `false`; после flush — `true`, если
  более поздняя команда не уничтожила сущность.
- Зарезервированный индекс не выдаётся `world.create()` до flush.
- Команды применяются строго в порядке добавления. Create, add, remove,
  destroy, снова add — это именно такой порядок; add после destroy упадёт с
  `DEAD_ENTITY`.
- Повторный destroy мёртвой/устаревшей сущности — документированный no-op.
  Add/remove на мёртвой сущности — `DEAD_ENTITY`.
- Ошибка останавливает flush: уже применённые команды не откатываются,
  упавшая команда и остаток очереди остаются в буфере. `clear()` освобождает
  неиспользованные reservation-ы и инвалидирует их handle-ы.
- Буфер нельзя применять к другому миру: `INVALID_COMMAND`.
- Если буфер с pending spawn-ами не будет ни применён, ни очищен, reservation
  останется занятой. Вызывающий код обязан вызвать `flush()` или `clear()`.

Тип компонента проверяется уже при постановке команды; живость сущности — при
применении, потому что её может создать более ранняя команда.

## 5. Системы и runner

`EcsSystem` — id и `(EcsFrame) -> Unit`. `EcsSchedule` хранит системы в порядке
регистрации; дубли id запрещены (`DUPLICATE_SYSTEM`). Расписание замораживается
после первого `EcsRunner.step`, поэтому набор систем на тик стабилен.

`EcsFrame` содержит:

- `world` — ECS-мир;
- `commands` — буфер текущего тика;
- `tick` — тик хоста, единственные часы ECS.

`EcsRunner(world, schedule, commands)`:

```text
step(tick):
  последовательно выполнить все системы в порядке регистрации
  world.flush(commands)  // ровно одна граница на тик
  вернуть EcsStepResult(tick, systemsRun, appliedCommands)
```

- Всё выполняется на вызывающем потоке, без параллелизма.
- Команды всех систем одного тика применяются один раз, после последней
  системы. Система не видит create другой системы до конца тика.
- Если система бросает исключение, оставшиеся системы не выполняются, flush не
  происходит; очередь остаётся для явного `flush()`, `clear()` или разбора.
- `EcsRunner.stats()` добавляет к статистике мира id систем в порядке
  регистрации.

## 6. Интеграция с engine plugin

```kotlin
val plugin = EcsPlugin(simulationOrder = 10) {
    add("movement") { frame ->
        frame.world.forEach(setOf(ComponentKey.of<Position>())) { entity ->
            val position = frame.world.require(entity, ComponentKey.of<Position>())
            frame.world.add(entity, ComponentKey.of<Position>(), position)
        }
    }
}

val app = EngineApp.builder()
    .addPlugin(plugin)
    .build()

val world = app.service<EcsWorld>()
val runner = app.service<EcsRunner>()
```

`EcsPlugin.install`:

- создаёт новый `EcsWorld`, `EcsSchedule` и `EcsRunner`;
- публикует `EcsWorld` и `EcsRunner` как typed services (`ServiceKey`);
- регистрирует один `Phase.Simulation` system с id `<pluginId>.simulation` и
  указанным `simulationOrder`;
- внутри engine-системы вызывает `runner.step(frame.tick)`.

Плагин не использует mutable singleton. Каждый экземпляр `EcsPlugin` владеет
своим миром и расписанием. В одном `EngineApp` можно подключить только один
`EcsPlugin`: типизированный сервис `EcsWorld` не допускает двух провайдеров
одного ключа. Несколько миров требует отдельных приложений или будущего
named-service дизайна, которого сейчас нет.

## 7. Диагностика

`EcsWorldStats`:

```text
aliveEntities: Int
componentCounts: List<EcsComponentCount> // key, count
registeredSystems: List<String>
```

- `componentCounts` сортируется по `ComponentKey.name`, содержит только ключи с
  `count > 0`;
- `registeredSystems` — порядок регистрации, не алфавитный;
- `toText()` стабилен для одинаковых данных и не содержит времени, адресов или
  identity hash.

Пример:

```text
alive entities: 3
components: 2
  org.example.Position: 3
  org.example.Velocity: 1
systems: 2
  movement
  ai
```

`world.stats()` даёт статистику без систем; `runner.stats()` — с системами.

## 8. Детерминизм

- Нет `System.nanoTime`, `System.currentTimeMillis`, `Instant.now`,
  `Random.Default` и wall clock.
- Нет hash-order в выдаче: индексы — `TreeSet`, компоненты — `TreeMap`,
  команды — FIFO deque, системы — `ArrayList` в порядке регистрации.
- `HashMap`/`HashSet` не используются для хранения состояния мира или порядка
  обхода.
- Одинаковая последовательность `create/destroy/add/remove/command/step`
  даёт одинаковые id, порядок запросов, порядок применения команд и
  `EcsWorldStats.toText()`.
- Детерминизм систем зависит от кода систем: они не должны читать wall clock,
  `Random.Default` или нестабильный порядок собственных коллекций.

## 9. Save/replay

Модуль не содержит сериализации и не добавляет секцию в `GameSave v1`.
JSON-снимки мира вынесены в отдельный модуль `:ecs-save` (см.
[ECS-SAVE.md](ECS-SAVE.md)).

- Компоненты — произвольные `Any`; кодеки принадлежат вызывающему коду и
  конкретной игре.
- `EntityId` имеет смысл только внутри конкретного экземпляра мира. Сохранять
  и восстанавливать нужно и таблицу слотов/generation-ов, и компоненты, и
  свободный список, если требуется побитовая совместимость handle-ов.
- Для этого `EcsWorld` предоставляет additive snapshot-API: `componentKeys`,
  `forEachComponent`, `slotCount`, `freeSlots`, `restoreEntity` и
  `restoreFreeSlot`.
- Replay может записывать команды в FIFO-порядке, но формат и версия — тоже
  ответственность вызывающего кода.
- Модуль не сериализует `EcsSchedule` и не является ECS-секцией автосейва;
  `:ecs-save` сохраняет только `EcsWorld`.

## 10. Отличия от Bevy

| Bevy | `:ecs-core` |
|---|---|
| Archetype ECS, `World`, `SystemParam`, `Res<T>` | Плоское хранение по ключам, явный `EcsWorld`, без reflection и `SystemParam` |
| Параллельный executor и detection конфликтов | Один поток, системы строго по порядку регистрации |
| Query-фильтры (`With`/`Without`/change detection) | Только `include`/`exclude` по `ComponentKey` |
| Resources в `World`, `insert_resource` | Сервисы `:engine-core` (`provide`/`require`) на уровне плагина |
| Sub-app, render world, extract schedule | Нет; внешний рендер остаётся отдельным контрактом |
| Автоматическая регистрация типов и reflection | Явные `ComponentKey`, compile-time типы |
| `PluginGroupBuilder` с override/disable | Обычный `EnginePlugin`; один `EcsPlugin` на приложение |

Это не клон Bevy и не «полный ECS»: модуль даёт минимальную детерминированную
основу, на которую жанровые модули могут навешивать свои компоненты и системы.

## 11. Ограничения и non-goals

- Нет archetype-ECS, параллельных систем, work-stealing, reflection-DI.
- Нет встроенной сериализации; JSON snapshot/restore живёт в отдельном `:ecs-save`,
  network replication не реализован.
- Нет multi-world manager-а: один `EcsPlugin` — один мир в приложении.
- Нет потокобезопасности: мир, расписание и буфер команд — single-threaded.
- Нет автоматического удаления «сиротских» компонентов за пределами
  `destroy`; удаление сущности очищает её компоненты.
- `generation` — `Int`; при `Int.MAX_VALUE` слот выводится из reuse вместо
  переполнения в отрицательное поколение. Практически это недостижимо.
- `destroy` обходит все ключи компонентов, чтобы очистить слот; это O(число
  ключей) на одно уничтожение.
- `query`/`forEach` материализуют snapshot; для очень больших миров это
  осознанный обмен памяти на предсказуемость и безопасность мутаций.
- Модуль не меняет slices, `FlightSession`, render contract, save/replay и не
  является миграцией существующих систем.

## 12. Проверка

```bash
./gradlew :ecs-core:test :ecs-core:check
./gradlew :engine-core:test
```

Тесты покрывают: жизненный цикл сущностей, generation/reuse, stale handles,
add/get/replace/remove/counts, dead-entity ошибки, include/exclude/order,
snapshot-безопасность, FIFO/reservation/clear команд, порядок систем, границу
flush, детерминизм повторных прогонов, plugin services и stats-порядок.
