# Аудит gameplay-фундаментов — 2026-12-10

Ветка: `agent/foundations-audit` (main `2c00acf7`).
Область: `world-streaming`, `world-streaming-ocpk`, `ecs-core`, `ecs-save`, `pathfinding`,
`procgen`, `behavior-tree`, `steering`, `turn-scheduler`, `card-core`, `input-actions`,
`destruction-core`; `engine-core` проверен только как точка интеграции ECS plugin.

Цель: реальные ошибки, нарушения детерминизма, утечки состояния/ресурсов, переполнения,
аллокации в горячих путях, отсутствующая валидация и пробелы в тестах. Это не стилевой проход:
каждое исправление либо меняет наблюдаемое поведение в сторону контракта, либо убирает
доказуемо лишнюю работу.

## 1. Сводка

| Severity | Найдено | Исправлено | Deferred | Только тест |
|---|---:|---:|---:|---:|
| Critical | 0 | 0 | 0 | 0 |
| High | 1 | 1 | 0 | 0 |
| Medium | 9 | 9 | 0 | 0 |
| Low | 21 | 6 | 15 | 0 |

Публичный API не ломался. Все изменения аддитивны или сохраняют существующие сигнатуры;
единственное ужесточение — явные `IllegalArgumentException` для заведомо невыделяемых
ring/disk и ранний retry слота на границе generation (обе ветки раньше были недостижимы или
приводили к менее понятной ошибке).

## 2. Таблица находок

| Severity | Модуль / файл | Находка | Действие | Почему |
|---|---|---|---|---|
| High | `world-streaming` / `WorldStreamer.applyLodChanges` | LOD-reload снимал resident и полагался на `issueLoads`, но не резервировал load-slot. При `maxLoadsPerTick <` числа изменений часть клеток выгружалась и не перезапрашивалась, вопреки контракту «old resident stays in place». | fixed | Теперь reload выдаётся сразу, учитывается и unload-, и load-бюджет; без load-slot изменение откладывается, resident остаётся. |
| Medium | `world-streaming` / `WorldStreamer.unloadForCapacity` | На каждую выгружаемую клетку заново фильтровался и сортировался весь `residents.keys`. | fixed | Candidate set снимается один раз; выгрузка только уменьшает его. Поведение и farthest-first порядок сохранены. |
| Low | `world-streaming` / `WorldStreamer.applyLodChanges` | `changes.sortBy { coord }` сортировал уже отсортированный обход `TreeMap`. | fixed | Убран лишний `O(k log k)` проход; порядок остался прежним. |
| Medium | `world-streaming` / `CellCoord` | `abs(x - other.x)` переполнялся на противоположных концах `Long`, давая отрицательные/неверные расстояния и ломая сортировку/радиусы. | fixed | Saturating `absoluteDifference`; обычные координаты не меняются. |
| Low | `world-streaming` / `CellCoord.ring/disk` | `ArrayList(radius * 8)` и `(2r+1)^2` переполняли `Int` и давали `NegativeArraySizeException`. | fixed | Явная проверка ёмкости и понятный `IllegalArgumentException` до аллокации. |
| Low | `world-streaming` / `StreamingConfig.lodDistanceBands` | Список хранится по ссылке, хотя контракт требует не мутировать его после конструктора. | deferred | Защитная копия в data class потребовала бы менять форму primary constructor/API; контракт уже задокументирован. |
| Low | `world-streaming` / pin + terminal failure | Pin обещает загрузку pinned-клетки, а terminal failure не ретраится, пока клетка не покинет retain; pinned-клетка retain не покидает. | deferred | Конфликт двух документированных политик; нужно продуктовое решение (pin сбрасывает failure или нет). |
| Medium | `world-streaming-ocpk` / `OcpkCellSource.close` | После `close()` pending/active requests и декодированные `handles` оставались сильно достижимыми. | fixed | Очистка bookkeeping и payload-ссылок; reader закрывается как раньше. |
| Medium | `world-streaming-ocpk` / `OcpkCellSource.pollResults` | Ловился только `AssetPackException`; `AssetPackReader.payload` может выбросить `IOException`/иное исключение канала, что нарушало «pollResults never throws». | fixed | Любое `Exception` чтения превращается в диагностический `Failed`; regression-тест закрывает underlying channel. |
| Low | `world-streaming-ocpk` / `CellPayload` | Base64 валидируется decode + повторный encode, что удваивает работу для крупных `bytes`. | deferred | Холодный путь формата; менять каноническую проверку без необходимости рискованно. |
| Low | `ecs-core` / `EcsWorld.advanceGenerationOrRetire` | Слот в generation `MAX-1` после destroy попадал в free set с generation `MAX`, которую `freeSlots` doc и snapshot loader считают retired. Round-trip такого состояния был невозможен. | fixed | Слот `MAX-1` теперь ретируется сразу и не попадает в free set. |
| Medium | `ecs-core` / `EcsWorld.query` | `include.sortedBy { name }` на каждый запрос плюс повторный lookup storage для каждой сущности. | fixed | Pre-resolve storage один раз; порядок результата по-прежнему entity index, независимость от порядка `include` покрыта тестом. |
| Low | `ecs-core` / `ComponentKey.name` | Строка имени вычислялась при каждом обращении (сортировки, registry, snapshots). | fixed | Имя кэшируется в `val`; `type`/`qualifier` неизменяемы. |
| Low | `ecs-core` / `EcsWorld.destroy` | Destroy сканирует все component storages, даже если у сущности нет компонентов. | deferred | Требует per-entity индекса компонентов — отдельный дизайн, не безопасный локальный патч. |
| Low | `ecs-core` / `EcsWorld.forEachComponent` | Snapshot аллоцирует `Pair` на каждый компонент. | deferred | Замена на параллельные массивы меняет нюанс «значения захвачены до callback»; выигрыш не оправдывает риск. |
| Low | `ecs-save` / `EcsSnapshotCodec` | Retired-слоты (`Int.MAX_VALUE`) не кодируются; при load пробелы становятся dead non-free слотами с generation 0. | deferred | `create()` ведёт себя так же (слот не переиспользуется); точная generation retired-слота не нужна контракту. |
| Medium | `procgen` / `WeightedTable.rollCount` | `max - min + 1` переполнялся для `0..Int.MAX_VALUE`, после чего `nextInt` получал отрицательный bound. | fixed | Span считается в `Long`; для обычных диапазонов расход RNG не изменился. |
| Low | `procgen` / `WeightedTable.roll` | Огромные counts могут развернуться в огромный список. | deferred | Явно задокументированная ответственность вызывающего; ограничение было бы продуктовым решением. |
| Medium | `steering` / `SteeringWorld.addAll` | Дубликат в середине batch бросал исключение после частичного добавления. | fixed | Сначала валидируется весь batch, затем мутация. |
| Low | `steering` / `SteeringSystem.orderedAgents` | Сортировка и копия на каждый step даже когда `SteeringWorld` уже хранит отсортированный список. | fixed | Fast-path для уже отсортированного входа; duplicate-проверка сохранена. |
| Low | `steering` / blender/neighbors | `SteeringBlender` аллоцирует `IndexedValue`; `Separation`/`Alignment`/`Cohesion` независимо сортируют соседей. | deferred | Кэш соседей изменил бы контракт вызова; выигрыш зависит от сценария. |
| Low | `turn-scheduler` / delay + interrupt | `delay(id)` не снимает уже стоящий interrupt, поэтому участник может отыграть interrupt раньше «конца раунда». | deferred | Взаимодействие примитивов не задано в docs; нужно решение по семантике. |
| Low | `turn-scheduler` / stun | Очень большой `stun` приводит к пропорционально большому числу auto-skip в одном `next()`. | deferred | Поведение задокументировано; ограничение — продуктовое решение. |
| Low | `card-core` / `CardDeck.instanceOf` | Линейный поиск instance в deck. | deferred | Не горячий путь; map добавила бы состояние/память в value-тип. |
| Low | `card-core` / `CardTable.create` | Кастомный config без стандартных зон падает позже с `INVALID_ZONE` на library-операции. | deferred | Явное требование стандартных зон сузило бы API; текущая ошибка стабильна. |
| Low | `input-actions` / `InputMap.contexts` | `contexts()` пересортировывал список при каждом `update` через `activeContexts`. | fixed | Список кэшируется в неизменяемом виде при построении map. |
| Medium | `destruction-core` / `DestructionState.applyImpact` | На каждый impact аллоцировался `ArrayList<Pair<PartId, Float>>` (target/parent/children). | fixed | Локальная функция сохраняет порядок target → parent → children без pair-list. |
| Medium | `destruction-core` / `PartGraph` descendants | Построение `descendantsOf` было `O(n² * depth)` (для каждого part перебирались все candidates и шёл подъём по родителям). | fixed | Один pre-order проход `O(n * depth)`; порядок descendants идентичен прежнему. |
| Low | `destruction-core` / `nearestAttachedPart` | `Float` squared distance может уйти в `Infinity` на экстремальных координатах, и точка не резолвится. | deferred | Экстремальные координаты вне игрового масштаба; смена на hypot — отдельная точность/перф-тема. |
| Low | `behavior-tree` / `BehaviorContext` | Публичный конструктор принимает отрицательный `tick`; `BehaviorTree` всегда начинает с 1. | deferred | Используется только диагностикой/относительными окнами; валидация не даёт выигрыша. |
| Low | `pathfinding` / heuristics | `MANHATTAN` с `EIGHT` неоптимален и задокументирован как недопустимый, но не запрещён конструктором. | deferred | Это осознанный выбор API; жёсткая проверка сломала бы валидные неоптимальные сценарии. |

## 3. Что проверено и чисто

Ниже — области, где дефектов не найдено; для них не добавлялись «декоративные» тесты.

- **pathfinding**: устойчивый heap tie-break `(f, g, sequence, y/r, x)`, отбрасывание устаревших
  open-entries, budget semantics (`start == goal`, ровно N expansions), corner policies,
  blocked/OOB start/goal, flow-field partial budget, graph duplicate/missing nodes. Существующие
  тесты покрывают equal-cost reproducibility и все статусы.
- **behavior-tree**: `Sequence`/`Selector` RESUME/RESTART, сброс running child, `Parallel`
  thresholds и failure precedence, `Repeat`/`Retry` bounded loops, `Cooldown`/`Timeout` tick
  semantics, `Guard` abort, trace eviction/`runningPaths`, blackboard typed access и stable order.
  `BaseNode.tick` снимает stack в `finally`, поэтому исключение не оставляет unbalanced path.
- **turn-scheduler**: round wrap, event order (RoundEnded → ON_ROUND_END → RoundStarted →
  ON_ROUND_START), effect expiry (`EffectTicked(0)` + `EffectExpired`), skip/stun precedence,
  delay current/upcoming, interrupts without round increment, side alternation, AP refresh/spend,
  remove/defeat active participant.
- **card-core**: hidden-info filtering (PUBLIC/OWNER_ONLY/HIDDEN + face-down + reveal), hand-limit
  ровно одно событие, reshuffle maxSize/RNG preflight/atomic move, cross-player owner update,
  one-zone invariant, deterministic tag/metadata order. Утечек скрытых id через snapshot не
  найдено.
- **input-actions**: context priority/consumption, edge history reset on context switch, buffer
  window (`N+1..N+ticks`), chord suppression, dead-zone/inversion/scale, negative axes, immutable
  builder output. `clampUnit` действительно `-1..1`, несмотря на соседство с `clamp`-именем.
- **ecs-save**: duplicate/order validation для entities/components/entries/freeSlots, conflict
  free-slot vs alive, retired generation, unknown policy FAIL/SKIP, atomic build в свежий world,
  `loadInto` проверяет пустой target, codec failures → `CODEC_FAILED`, byte-identical
  save/load/save.
- **procgen**: SplitMix64 test vectors, fork/stream derivation от constructor seed, rejection
  sampling, Fisher-Yates/partial shuffle, dungeon placement/corridor/door determinism.
- **steering**: StrictMath angles, saturating tick counter, id-derived overlap direction, conflict
  resolution, `maxForce`/`maxSpeed` limiting, deterministic snapshot text, path/wander explicit
  state.
- **destruction-core**: distribution order, cascade recursion and `detachedParts` order,
  deformation caps, repair/reset event semantics, snapshot sorted by part id, validation ranges.
- **engine-core**: не изменялся. `EcsPlugin` использует только `EngineContext.provide` и
  `addSystem`; изменения ECS не затрагивают `ServiceKey`/`PluginGroup`.

## 4. Детерминизм и запрещённые паттерны

Поиск по `src/main` всех перечисленных модулей не нашёл `kotlin.random`, `Random.Default`,
wall-clock (`System.nanoTime/currentTimeMillis`, `Instant.now`, `LocalDate*`, `Clock.system`),
`UUID.randomUUID`, `parallelStream` или identity hash. `HashMap`/`HashSet` встречаются только
как lookup/membership (hex pathfinding, weighted graph search, snapshot validation, input
consumed/suppressed, card uniqueness, cycle detection) и никогда не итерируются в наблюдаемом
порядке. Новый source-scan тест не добавлялся, потому что ни один запрещённый паттерн не
проник в модули; существующие `procgen/DeterminismRulesTest` и
`card-core/CardDeterminismRulesTest` остаются в силе.

Отдельно проверены: отсутствие locale-зависимого форматирования в новых путях
(`DestructionSnapshot` использует `Locale.ROOT`), отсутствие `String.format`/`toString` в
сортировках, стабильные tie-break'и и явный caller-owned tick вместо часов.

## 5. Регрессионные тесты к исправлениям

| Исправление | Тест |
|---|---|
| LOD reload резервирует load-slot | `StreamerLifecycleTest.lod changes stay resident when the load budget cannot replace them` |
| Saturating `CellCoord` distances | `CellMathTest.extreme distances saturate instead of wrapping` |
| Ring/disk capacity guard | `CellMathTest.impossible ring and disk capacity is rejected before allocation` |
| OCPK close cleanup | `OcpkCellSourceTest.close clears pending requests and loaded handles` |
| OCPK read-exception containment | `OcpkCellSourceTest.reader io failure is reported as a failed result instead of throwing` |
| ECS MAX-generation retirement | `EcsSnapshotApiTest.max generation slot retires instead of entering the free set` |
| ECS query order independence | `EcsQueryTest.query result does not depend on include set iteration order` |
| Weighted full-range count | `WeightedTableTest.full int count span does not overflow or consume extra randomness` |
| Steering atomic addAll | `BlenderAndSystemTest.world addAll rejects a partial batch without mutating the world` |
| Steering sorted fast path | `BlenderAndSystemTest.ordered agents fast path keeps the contract for sorted input` |
| PartGraph deep descendants | `PartGraphTest.deep chains keep deterministic descendant order` |

Performance-only изменения (capacity unload batch, LOD sort removal, ECS storage pre-resolve,
`ComponentKey.name` cache, `InputMap.contexts` cache, destruction pair-list removal) сохраняют
поведение; их покрывают существующие тесты соответствующих модулей плюс перечисленные
order/descendant тесты.

## 6. Проверка

Выполнено в рабочем worktree (Windows, Gradle 8.13, JVM 17):

```text
.\gradlew.bat :world-streaming:test :world-streaming-ocpk:test :ecs-core:test :ecs-save:test
.\gradlew.bat :pathfinding:test :procgen:test :behavior-tree:test :steering:test
.\gradlew.bat :turn-scheduler:test :card-core:test :input-actions:test :destruction-core:test
.\gradlew.bat :engine-core:test
```

Итог по XML-отчётам:

| Модуль | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| world-streaming | 47 | 0 | 0 | 0 |
| world-streaming-ocpk | 25 | 0 | 0 | 0 |
| ecs-core | 60 | 0 | 0 | 0 |
| ecs-save | 26 | 0 | 0 | 0 |
| pathfinding | 47 | 0 | 0 | 0 |
| procgen | 49 | 0 | 0 | 0 |
| behavior-tree | 50 | 0 | 0 | 0 |
| steering | 57 | 0 | 0 | 0 |
| turn-scheduler | 46 | 0 | 0 | 0 |
| card-core | 48 | 0 | 0 | 0 |
| input-actions | 36 | 0 | 0 | 0 |
| destruction-core | 44 | 0 | 0 | 0 |
| engine-core | 43 | 0 | 0 | 0 |
| **Итого** | **578** | **0** | **0** | **0** |

`BUILD SUCCESSFUL` для всех четырёх команд. Native/Rust, render, net, physics, race, UI,
AI adapters и asset-pipeline не запускались и не изменялись.
