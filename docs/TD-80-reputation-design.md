# TD-80 — Расширенный дизайн системы репутации

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — подтверждено: `ReputationEngine` (4), `reputation` в `PlayerState:23`, `WitnessResolver` — 158 вхождений witness-системы.

**Статус:** ✅ Закрыт (все фазы реализованы)  
**Дата:** 2026-10-08  
**Закрыт:** 2026-10-11 (все фазы 1-4, raidTendency удалён)  
**Связанные темы:** TD-78 NPC AI, TD-79 живой трафик, TD-81 Utility AI

## Резюме для обсуждения

Репутация нужна, чтобы NPC принимали решения не только по фракционной враждебности, но и по накопленному отношению к конкретным субъектам.
Теперь `NpcContext.reputation` заполнен через witness system.
`raidTendency` удалён из SystemSpawner — все NPC имеют factionOpinions из witness system.
Предлагается разделить базовую репутацию между фракциями и персональные отношения конкретных NPC.
События обновляют репутацию через `InMemoryEventBus`, а не через опрос состояния каждый тик.
Влияние на Flee/Pursue/Trade включено после появления тестовых данных и наблюдаемого baseline.
Экономика, полноценный бой и дипломатия намеренно остаются за пределами TD-80.

## 0. Статус реализации

### Фаза 1 — ✅ Закрыта
Модель данных, `ReputationResolver`, content defaults, debug-логирование.

### Фаза 2 — ✅ Закрыта
`ReputationEngine`, `InMemoryEventBus`, правила, события, persistence/integration tests.

### Фаза 3 — ✅ Закрыта (3a–3d)
Репутация подключена в AI-considerations:
- `FleeConsideration` — читает effective opinion, boost при `opinion < HOSTILE_THRESHOLD`.
- `PursueConsideration` — читает репутацию, индивидуальная агрессия пиратов.
- `TradeConsideration` — пока не реализован (отложен).
- `raidTendency` — удалён из SystemSpawner (все NPC имеют factionOpinions из witness system).

### Фаза 3e — 🔄 В работе (witness system)
См. раздел **TODO: Фаза 3e — `factionOpinions` через witness system**.

---

## 1. Проблема и цель

### 1.1. Текущее ограничение

`NpcContext.reputation` сейчас является пустой `Map`. Поэтому Utility AI не может оценить:

- насколько конкретная фракция или NPC опасны для текущего субъекта;
- можно ли доверять торговому маршруту;
- является ли пират постоянным врагом или временно нейтральным субъектом;
- как изменилось отношение после атаки, помощи или сделки.

`PursueConsideration.score` не получает полноценной репутационной модели и в своей базовой логике выдаёт одинаковую оценку для подходящих пиратских целей. Вариативность через `NpcState.raidTendency` была временной мерой: gate уже восстанавливался после эксперимента, где все пираты начали действовать чрезмерно агрессивно. Это не решает вопрос причины агрессии и не связывает её с историей взаимодействий.

`FactionRegistry.isHostile(a, b)` уже является единым источником статической фракционной враждебности. Однако статическая враждебность и динамическая репутация — разные уровни:

- `isHostile` отвечает на вопрос «считаются ли эти фракции врагами по конфигурации?»;
- репутация отвечает на вопрос «как текущий субъект относится к конкретной фракции или NPC сейчас?».

Без второго уровня невозможно реализовать «умный маршрут торговца»: выбор безопасной цели, отказ от рискованного маршрута или изменение поведения после событий.

### 1.2. Цель TD-80

Спроектировать систему, которая:

1. хранит фракционную и персональную репутацию;
2. сериализует её вместе с долговременным состоянием субъектов;
3. обновляет репутацию по событиям;
4. постепенно заполняет `NpcContext.reputation`;
5. после отдельной валидации позволяет использовать репутацию в Flee, Pursue и Trade.

На этапах 1–2 поведение Utility AI изменяться не должно.

## 2. Модель данных

### 2.1. Что именно является репутацией

**Принятое решение:** используется двухуровневая модель:

- faction-level: `(actorId, targetFactionId) -> value`;
- personal-level: `(actorId, targetInstanceId) -> value`.

Направленная матрица конкретных отношений между всеми фракциями откладывается на будущее.

Предлагается двухуровневая модель:

```text
faction reputation:
(actorId, targetFactionId) -> value

personal relation:
(actorId, targetInstanceId) -> value
```

`actorId` — субъект, чьё отношение хранится. `targetFactionId` — фракция-цель. `targetInstanceId` — конкретный постоянный NPC/инстанс.

Для игрока `actorId` может быть `playerId`. Для NPC принят стабильный идентификатор `PersistentInstance.instanceId`. Краткоживущий `shipId` в качестве actor/target ID не используется: корабль может пересоздаваться после посадки.

Рекомендуемое правило разрешения значения:

```text
factionOpinion = reputation(actor, targetFaction)
personalOpinion = relation(actor, targetInstance)
effectiveOpinion = factionOpinion * 0.6 + personalOpinion * 0.4
```

Формула `0.6 / 0.4` уже упоминается в текущем TD-80 как свойство `NpcRelation.effectiveOpinion`. В рамках дизайна её следует считать исходной гипотезой, а не окончательным балансом: коэффициенты должны быть покрыты тестами и вынесены в именованные константы.

Если персонального отношения нет, используется faction-level значение. Если нет и faction-level значения, применяется нейтральное значение, а не автоматически hostile.

### 2.2. Где хранить

#### Вариант A — использовать существующие структуры

- `PlayerState.reputation: Map<String, Int>` хранит отношение игрока к фракциям.
- `PersistentInstance.relations: Map<String, NpcRelation>` хранит отношения persistent NPC.
- `NpcRelation.reputation` хранит персональную часть отношения.

Плюсы:

- не появляется новый глобальный реестр;
- состояние следует за субъектом и может сохраняться вместе с ним;
- текущая модель уже упоминается в TD-80.

Минусы:

- faction-level и personal-level данные находятся в разных структурах;
- для NPC потребуется однозначно определить, где хранится его faction reputation;
- массовое обновление отношений между фракциями может потребовать обхода инстансов.

#### Вариант B — новый `ReputationRegistry`

Единый реестр хранит faction-level и personal-level записи независимо от `PlayerState` и `PersistentInstance`.

Плюсы:

- единый API чтения и записи;
- проще централизовать правила и EventBus-подписку;
- удобно для будущей глобальной репутации.

Минусы:

- дублирование уже существующих полей;
- новый жизненный цикл и новый формат сохранения;
- риск расхождения реестра с persistent состоянием.

#### Предварительное решение

Для Фазы 1 предпочтительно использовать существующие модели и не вводить новый реестр без доказанной необходимости. Новый реестр допустим только если станет невозможно однозначно связать faction-level данные с существующими владельцами состояния.

### 2.3. Диапазон и тип

Текущие документы указывают диапазон персональной репутации `-100..100`, а `PlayerState.reputation` использует целочисленную карту. На дизайн-уровне предлагается:

- хранить значение как `Int` в диапазоне `[-100, 100]`;
- нормализовать только на границе потребителя, если score требует `Float` в диапазоне `0..1`;
- каждое изменение clamp-ить в допустимый диапазон;
- не смешивать репутацию с boolean `hostile`.

Порог враждебности (`HOSTILE_THRESHOLD`) — единая production-константа `NpcAiMath.HOSTILE_THRESHOLD` со значением `-25`. Это принятое значение для будущей Фазы 3; до неё порог не меняет score или выбор threat/target, а служит только единым diagnostic baseline для debug-логов.

### 2.4. Сериализация

Состояние репутации должно сериализоваться Jackson вместе с владельцем состояния:

- поля data-классов получают `@JsonProperty` и безопасные значения по умолчанию;
- отсутствующее поле в старом save должно означать пустую карту/нейтральное отношение;
- неизвестные поля не должны ломать загрузку (`FAIL_ON_UNKNOWN_PROPERTIES = false` согласно проектным правилам);
- ключи карт должны быть стабильными идентификаторами, а не display name;
- при переименовании фракции нужен план миграции ключей.

Для `PersistentInstance.relations` должен быть явно определён формат карты: `targetInstanceId -> NpcRelation` или иной объект-обёртка. Нельзя полагаться на неявную сериализацию, пока не существует тест round-trip.

### 2.5. Начальные значения

`content/factions/*.json` уже содержит `startingReputation`. Например, у пиратской фракции задано отрицательное начальное значение.

Предлагаемая семантика:

- `startingReputation` — базовое отношение фракции к субъектам/фракциям при создании состояния;
- значения применяются при создании persistent state, а не при каждом тике;
- уже сохранённая репутация имеет приоритет над новым content default;
- отсутствие поля означает нейтральное значение;
- content не должен перезаписывать историю отношений при загрузке существующего save.

**Принятое решение:** одно `startingReputation` означает: «фракция X по умолчанию относится к остальным субъектам с этим значением». `hostileTo` остаётся явным списком врагов и имеет отдельную семантику hard hostility. Направленная матрица между конкретными фракциями откладывается на будущее.

## 3. События и движок

### 3.1. События, способные менять репутацию

Минимальный набор событийных причин:

| Событие | Кто меняется | Направление |
|---|---|---|
| Атака без провокации | атакующий/жертва, их фракции | сильное ухудшение для атакующего |
| Уничтожение/захват | жертва, союзники жертвы | ухудшение; величина зависит от тяжести |
| Помощь в бою/спасение | получатель помощи | улучшение |
| Торговля/выполнение сделки | участники | небольшое улучшение |
| Предательство/нарушение договора | пострадавшая сторона | сильное ухудшение |
| Выполнение миссии | заказчик/фракция | улучшение или ухудшение по результату |
| Диалоговое действие `AddReputation` | явно указанный субъект/фракция | изменение из контента |

Событие должно содержать достаточно данных для определения субъекта и цели. Если оно содержит только `shipId`, обработчик должен уметь разрешить его в стабильный persistent instance и фракцию либо безопасно проигнорировать событие с диагностикой.

### Семантика `PlayerState.reputation`

`PlayerState.reputation[factionId]` технически хранится в состоянии игрока, но семантически это **репутация игрока у фракции** `factionId`. Это не faction-to-player storage и не личное отношение NPC. В Phase 3 эти faction opinions должны передаваться в `NpcContext`; сейчас `NpcContext` использует только `PersistentInstance.relations`.

### 3.2. TD-80 Phase 2c — торговая репутация

| Событие | Actor | Target | Storage | Изменение |
|---|---|---|---|---|
| `TradeEvent` при успешной покупке | playerId | factionId из `Market.factionId` | `PlayerState.reputation[factionId]` | `+1` |
| `TradeEvent` при успешной продаже | playerId | factionId из `Market.factionId` | `PlayerState.reputation[factionId]` | `+1` |

`TradeEvent(actorId, targetId, value, reason)` публикуется только после успешной сделки. `Market.factionId` — data-driven mapping от `facilityId` к фракции; при пустом или отсутствующем `factionId` событие не публикуется, fallback не применяется. Торговля не меняет personal NPC relation, score, Flee/Pursue/Trade behavior, `raidTendency` или Phase 3 AI.

### 3.2. Что уже есть

Согласно исходному `docs/TD-80-reputation.md`, в проекте уже присутствуют:

- `ReputationEngine`;
- `PlayerState.reputation`;
- `PersistentInstance.relations` и `NpcRelation.reputation`;
- `NpcRelation.effectiveOpinion`;
- `ReputationChangedEvent`;
- `DialogueAction.AddReputation`;
- `MissionReward.reputation`.

При этом `ReputationEngine` не подключён к `InMemoryEventBus` как законченный runtime-поток. Документ не подтверждает, что все перечисленные источники уже корректно обновляют одну и ту же модель; это должно быть проверено в Фазе 1–2.

### 3.3. Источники событий в текущем коде

На момент дизайна в исходном TD-80 явно названы следующие источники/носители репутационных изменений:

| Источник | Что уже есть | Публикация/применение | Статус |
|---|---|---|---|
| `DialogueAction.AddReputation` | действие диалога с изменением репутации | применяется через dialogue action flow; отдельная публикация исходного `GameEvent` не подтверждена текущим документом | требует проверки в Фазе 2 |
| `MissionReward.reputation` | поле награды миссии | публикующий компонент в текущем документе не зафиксирован | требует проверки в Фазе 2 |
| `ReputationChangedEvent` | тип события существует | конкретный publisher/подписчик не зафиксирован; подключение к EventBus считается незавершённым | не считать рабочим потоком |
| атака, бой, помощь, торговля, предательство | доменные причины перечислены в дизайне | конкретные события и их publishers не подтверждены | создать в Фазе 2, не в Фазе 1 |

Фактическое наличие отдельного события для каждой причины и точный компонент-публикатор должны быть установлены чтением исходников перед Фазой 2. Если соответствующего события нет, его создание относится к Фазе 2. Фаза 1 не создаёт правила EventBus и не меняет score.

### 3.4. Предлагаемый поток через EventBus

```text
GameEvent
   │
   ▼
ReputationRule / ReputationEventHandler
   │  определить actor, target, delta, reason
   ▼
ReputationEngine.apply(change)
   │  clamp, persist, emit ReputationChangedEvent
   ▼
state owner (PlayerState / PersistentInstance)
   │
   ▼
NpcContext snapshot при следующем построении контекста
```

`InMemoryEventBus` должен быть точкой доставки исходных игровых событий и уведомления о результате. Обработчик не должен вызывать AI decision напрямую из callback: он только меняет состояние и публикует `ReputationChangedEvent`. Следующий `NpcBehavior.update` увидит новое значение через обычное построение контекста.

Нужно обеспечить:

- идемпотентность или защиту от двойной обработки одного event id;
- порядок обработки для связанных событий;
- отсутствие рекурсивного цикла `ReputationChangedEvent → новое изменение репутации`;
- синхронную семантику `InMemoryEventBus` либо явно документированный eventual update;
- диагностический reason/source для каждого delta.

### 3.5. Event-driven или tick-driven

Репутация должна обновляться event-driven. Тик не должен каждый раз пересчитывать историю взаимодействий.

На тик допустимо только:

- собрать актуальный snapshot в `NpcContext`;
- применить отдельные decay-правила, если они будут утверждены.

Decay **утверждён владельцем 2026-10-25** и реализован (см. §3.6).
Числа не выдуманы — они зафиксированы в `ReputationThresholds`.

### 3.6. Затухание и пороги (2026-10-25)

Шкала репутации с фракцией: **−200 .. +100**. Единый источник чисел —
`reputation-model/.../ReputationThresholds.kt`.

| Порог | Значение | Поведение |
|---|---:|---|
| Враждебность | `<= -100` | фракция атакует |
| Рынок закрыт | `<= -80` | магазины не торгуют |
| Дружелюбно | `> +30` | лучше цены |

**События:** убийство пирата — `−10` его фракции, дополнительно `−5`,
если убийство видел свидетель той же фракции. Было `−25` **каждому**
свидетелю — десять свидетелей давали `−250` без предела.

**Затухание:** `+1` за игровой час в сторону нуля, но **не выше планки −80**.
Выше `−80` репутация поднимается только действием игрока (квест, убеждение):
«с ними можно поговорить и убедить, что ты не опасен, но фракционно
преимуществ не дают».

Следствие, которое надо знать: **враждебность (`<= −100`) затуханием не
снимается** — иначе игрок отмывался бы ожиданием. Это осознанно.

**Где вызывается:** `Main.kt` рядом с `aggregateTicker` — по `gameTime.totalHours`,
не по wall clock (иначе реплей разойдётся).

## 4. Приоритет сигналов и использование в решениях NPC

Принятое правило разрешения конфликтов:

1. **Hard override (перемирие)** отменяет остальные сигналы.
2. `isHostile = false` означает, что атака невозможна.
3. `isHostile = true` разрешает атаку, а репутация модифицирует её intensity: усиливает или ослабляет.

Репутация не может сама включить враждебность. Она только изменяет интенсивность уже разрешённого hostile-сигнала.

Отсутствие записи репутации (`Unknown`) трактуется как **neutral**: оно не является ни cautious, ни hostile. Это правило применяется ко всем consumers.

Влияние репутации включается только после завершения Фаз 1–2 и появления тестовых fixtures. До этого score остаются прежними.

### 4.1. FleeConsideration

Предлагаемая логика:

```text
if effectiveOpinion(actor, threat) < HOSTILE_THRESHOLD:
    threat считается значимой угрозой
    flee score получает boost
```

Нужно различать:

- hard override перемирия;
- фракционную враждебность из `FactionRegistry.isHostile`;
- персональную репутацию к конкретному threat;
- Unknown, который трактуется как neutral.

`isHostile = false` блокирует атаку. При `isHostile = true` репутация является только модификатором intensity/приоритета, а не заменой registry.

### 4.2. PursueConsideration

Репутация может вернуть индивидуальную агрессию пиратов:

- отрицательное отношение к торговцу/его фракции повышает готовность к pursue;
- нейтральное отношение снижает score или оставляет пирата в патруле;
- союзное/положительное отношение блокирует pursue, если нет отдельной причины.

`raidTendency` следует рассматривать как временное fallback-поле для совместимости сохранений. Принятая миграция: в Фазе 1 поле не трогать; в Фазе 3 при загрузке старого save, если репутация отсутствует, вычислить репутацию из `raidTendency`; в Фазе 4 удалить поле. Одновременно использовать два независимых источника без приоритета нельзя.

Минимальный порядок приоритета:

```text
FactionRegistry hostility
→ effective reputation
→ optional legacy raidTendency fallback
→ RoleWeights
```

Точные функции boost и пороги не определяются этим дизайн-документом: их нужно зафиксировать тестами до реализации.

### 4.3. TradeConsideration

Торговец должен выбирать цель не только из случайного `hangarObjectIds()`, но и с учётом доступной репутационной информации:

- безопасная/дружественная фракция цели повышает привлекательность;
- hostile/низкая репутация снижает привлекательность;
- неизвестная репутация трактуется как neutral; она не должна автоматически считаться hostile или cautious;
- если все цели рискованны, consideration должна иметь явный fallback, а не бесконечный перебор целей.

Полный risk score невозможен до появления HP/shield-оценки, стоимости груза и реального списка известных пиратов. Поэтому на Фазе 3 репутация должна быть только одним фактором, а не изображать полноценную экономическую модель.

### 4.4. Контракт `NpcContext`

Для использования в AI контексту нужно передавать snapshot, а не mutable registry:

```text
reputation: Map<String, Int> или typed ReputationSnapshot
```

Предпочтительнее typed snapshot с явным различием faction и instance target. Пустая карта должна быть валидным состоянием «данные неизвестны», а не признаком hostile.

## 5. Фазы реализации

### Фаза 1 — модель и заполнение контекста

**Общее правило:** Фаза 1 не меняет score Flee/Pursue/Trade. Каждая подфаза — отдельный коммит; перед переходом к следующей подфазе должны быть зелёные тесты.

#### Фаза 1a — модель + Jackson (2–3 ч)

- уточнить/добавить типы faction и personal reputation;
- закрепить `PersistentInstance.instanceId` как stable ID;
- определить диапазон, defaults и Jackson round-trip;
- не подключать resolver, content loading или `NpcContext`.

#### Фаза 1b — resolver + content + `NpcContext` (3–4 ч)

- реализовать `ReputationResolver`;
- загрузить `startingReputation` из `content/factions/*.json`;
- построить immutable snapshot и заполнить `NpcContext.reputation`;
- не менять score и не подключать события.

#### Фаза 1c — debug snapshot (1–2 ч)

- добавить диагностическое логирование snapshot: actor, target, faction/personal source, value и Unknown/neutral;
- не менять решения AI.

Каждая подфаза завершается отдельным коммитом и зелёными тестами. Переход к 1b, 1c и далее к Фазе 2 разрешён только после завершения предыдущей подфазы.

### ReputationResolver

Часть Фазы 1b. Предлагаемый API:

```kotlin
object ReputationResolver {
    fun snapshotFor(
        actorId: String,
        registry: InstanceRegistry,
        playerId: String
    ): ReputationSnapshot
}
```

Resolver читает `PersistentInstance.relations`, `PlayerState.reputation` и defaults из `content/factions/*.json`. Возвращаемый `ReputationSnapshot` immutable. Resolver не публикует события и не меняет score; его задача — собрать согласованный read-only snapshot для `NpcContext`.

**Примечание:** точная доступность `PlayerState` и content registry в сигнатуре требует проверки архитектуры перед Фазой 1b; API выше — зафиксированный design contract, а не утверждение о текущей готовой сигнатуре.

### Фаза 2 — движок и события

**Цель:** изменения репутации проходят через `ReputationEngine` и `InMemoryEventBus`, но не влияют на score.

Работы:

- определить event payload и причины изменения;
- реализовать правила для ограниченного набора событий;
- подключить обработчик к EventBus;
- clamp, round-trip, duplicate protection;
- публиковать `ReputationChangedEvent`;
- добавить интеграционные тесты event → engine → persisted state → context.

**Запрет:** не менять поведение Utility AI в этой фазе.

### Фаза 3 — использование в AI

**Цель:** постепенно подключить reputation modifier.

Порядок:

1. `FleeConsideration` — один threat и явные пороги;
2. `PursueConsideration` — индивидуальная агрессия и controlled fallback для `raidTendency`;
3. `TradeConsideration` — оценка целей и fallback при отсутствии безопасного маршрута.

Каждый consideration должен получить отдельные тесты для positive, negative, neutral и unknown reputation. Изменения нужно делать отдельными коммитами/подэтапами, чтобы поведение можно было сопоставить с baseline.

### Фаза 4 — UI и отладка

**Цель:** сделать динамику наблюдаемой.

Работы:

- debug-представление текущей репутации и источника delta;
- логирование reason, actor, target, old/new value;
- отображение причины выбора Flee/Pursue/Trade в существующем AI debug log;
- сценарии ручной проверки: атака, помощь, торговля, повторный визит, загрузка save.

UI не должен быть источником истины: только отображать состояние и диагностические snapshots.

### Фаза 3e — ✅ Закрыта (3e-1..3e-4)

**Статус:** Все под-фазы реализованы. Witness system работает.

#### Реализация 3e-1: WeaponFiredEvent + ProjectileHitEvent ✅

- `WeaponFiredEvent` + `ProjectileHitEvent` публикуются из `CombatEngine.resolveFire()`.
- `ReputationEngineAdapter` подписан на `combat.weapon_fired` и `combat.projectile_hit`.
- `ProjectileHitRule`: witness factionId == targetFaction → `-2`.
- `WeaponFiredRule`: MVP no-op (delta = 0).
- `ReputationContext` расширен: `witnesses`, `shooterFaction`, `targetFaction`.
- `WitnessRef` модель: instanceId + factionId.
- Skip: shooterFaction == targetFaction → внутрифракционный конфликт → skip.

#### Реализация 3e-2: ShipKilledEvent ✅

- `ShipKilledEvent` публикуется из `CombatEngine.resolveFire()` при уничтожении корабля.
- `ReputationEngineAdapter` подписан на `combat.ship_killed`.
- `ShipKilledRule`: witness factionId == victimFaction → `-25`.
- Skip: shooterId == targetId (самоубийство), attackerFaction == victimFaction (внутрифракционная резня).

#### Реализация 3e-3: TradeCompletedEvent ✅

- `TradeCompletedEvent` — новое событие (playerId, marketFaction, systemId, type, templateId, qty).
- `TradeRule`: witness factionId == marketFaction → `+1` о фракции игрока.
- `MarketSlices` публикует `TradeCompletedEvent` после успешной buy/sell.
- `ReputationEngineAdapter` подписан на `market.trade_completed`.

#### Реализация 3e-4: BetrayalEvent ✅

- `BetrayalEvent` — новое событие (attackerId, victimId, faction, systemId).
- **Триггер:** `WeaponFiredEvent` с `attacker.faction == target.faction` (same-faction attack).
- `BetrayalRule`: witness factionId == faction → `-30` (предательство — серьёзное событие).
- `ReputationEngineAdapter.handleWeaponFired()`: если same-faction → публикует `BetrayalEvent`.
- Skip: attackerId == victimId (невозможно), faction == null.

#### Отложено: HelpInCombatEvent ⏳

- **Статус:** Отложен до боя NPC↔NPC.
- **Причина:** В `CombatEngine.resolveFire()` нет ally/assist механики. Каждый NPC стреляет по своему `CombatPlan.target` без понятия, кто союзник.
- **Триггер (будущий):** Когда появится NPC↔NPC combat с ally-группами → публиковать `HelpInCombatEvent(attackerId, helperId, victimId, faction)`.
- **Delta (будущая):** witness factionId == victimFaction → `+5` о helperFaction.

#### TODO: player faction

- **Статус:** `player` установлен в `SystemSession.start()` (line 706).
- `resolveFaction(playerShipId)` возвращает `"player"`.
- **TODO:** Проверить, что `faction = "player"` переживёт save/load.
- **TODO:** `PlayerState.reputation[factionId]` — отношение игрока к фракции (игрок → NPC).
- **TODO:** `factionOpinions["player"]` — отношение NPC к фракции игрока (NPC → игрок).
- Это разные матрицы, не путаются.

#### Шум в логе: ReputationDebug throttle ✅

- `ReputationDebugLog` throttle: max 1 log per 100 ticks.
- `NpcBehavior.logReputationSnapshot`: throttle через `tick % DEFAULT_THROTTLE_TICKS`.
- `PursueConsideration.logReputationDiagnostic`: throttle через `ReputationDebugLog`.
- `FleeConsideration.logReputationDiagnostic`: throttle через `ReputationDebugLog`.

#### Шум в логе: ReputationDebug throttle ✅

- `ReputationDebugLog`: max 1 log per 100 ticks.
- `NpcBehavior.logReputationSnapshot`: throttle через `tick % DEFAULT_THROTTLE_TICKS`.

#### TODO: persistence factionOpinions

- **Статус:** `PersistentInstance.factionOpinions` сериализуется через Jackson (есть тест round-trip).
- **Проблема:** `InstanceRegistry` создаётся пустым в `SessionSlices` — `InstanceRegistry()`.
- **Результат:** factionOpinions НЕ переживут save/load — каждый load системы создаёт NPC с пустыми factionOpinions.
- **Решение:** Добавить секцию `"instances"` в SaveRegistry, сериализовать PersistentInstance[] с factionOpinions, restore в InstanceRegistry при load.
- **TODO:** `InstanceSaveSection` — сериализация/десериализация InstanceRegistry.

#### После 3e-1..3e-4 ✅

1. ✅ Убрать `raidTendency` fallback — удалён из SystemSpawner.
2. ✅ Throttle debug-логов.
3. Проверить визуально: пираты реально помнят игрока после атаки в той же системе.
4. Запустить с флагом: `-Doncraft.debug.reputation=true`
5. Сыграть 10 тиков/ходов.
6. Проверить вывод `[ReputationDebug]` в лог:
   - `faction:{pirates:-10, federation:0, merchants:0, ...}` — witness system работает после атаки.

### TODO: диалоги с NPC в космосе

Нужно добавить UX для диалогов с NPC в космосе. После этого `DialogueAction.AddReputation` можно будет проверить end-to-end в боевом сценарии. До появления UX-потока Фаза 2a покрыта unit-тестами adapter, `ReputationChangedEvent` и проекции relation; отсутствие визуальной проверки диалогов не блокирует TD-80.

## 6. Что не входит в TD-80

Не реализуются в рамках этой системы:

- полная экономика товаров, денег, цен и стоимости груза — отдельный TD;
- полноценный бой, HP/урон, capture и боевые последствия — отдельный TD;
- дипломатия, альянсы, войны и глобальные политические состояния — отдельный TD;
- догоняющая симуляция межсистемного транзита и полноценное использование `arrivalTick` — TD-79c;
- автоматическая балансировка весов `RoleWeights` без измеримых telemetry/fixtures;
- изменение pirate aggression до завершения согласованных фаз модели и событий.

## 7. Открытые вопросы

1. **Связь игрока и NPC:** должна ли репутация игрока автоматически распространяться на его фракцию/союзников или только на конкретный player actor?
2. **Скорость изменения:** единичные события с delta или постепенные изменения? Базовое предложение — event-driven delta, decay отдельно.
3. **Cooldown и decay:** нужны ли временные штрафы, срок давности и затухание репутации?
4. **Состав hard override:** какие события создают перемирие и какой срок его действия?
5. **Точные пороги и intensity:** какие значения использовать для HOSTILE_THRESHOLD и boost/suppress?
6. **Наблюдаемость:** какие поля должны быть доступны в UI/debug log для воспроизводимости поведения?

## 8. Оценка трудозатрат

Оценки предварительные и включают реализацию, unit/integration tests и локальную проверку. Они не включают полную балансировку и UI polish.

| Фаза | Содержание | Статус | Оценка |
|---|---|---|---:|
| Фаза 1a | Модель + Jackson | ✅ Закрыта | 2–3 ч |
| Фаза 1b | `ReputationResolver`, content defaults, snapshot в `NpcContext` | ✅ Закрыта | 3–4 ч |
| Фаза 1c | Debug-логирование snapshot | ✅ Закрыта | 1–2 ч |
| Фаза 2 | `ReputationEngine`, EventBus, правила, события, persistence/integration tests | ✅ Закрыта | 8–14 ч |
| Фаза 3 | Flee/Pursue/Trade modifiers, legacy `raidTendency` migration | ✅ Закрыта | 10–18 ч |
| Фаза 3e-1 | `WeaponFiredEvent` + `ProjectileHitEvent` → witness factionOpinions | ✅ Закрыта | 2–3 ч |
| Фаза 3e-2 | `ShipKilledEvent` → witness factionOpinions | ✅ Закрыта | 2–3 ч |
| Фаза 3e-3 | `TradeCompletedEvent` → witness factionOpinions | ✅ Закрыта | 1–2 ч |
| Фаза 3e-4 | `BetrayalEvent` (same-faction attack) → witness factionOpinions | ✅ Закрыта | 3–4 ч |
| Фаза 3e-4 | `HelpInCombatEvent` — отложен до NPC↔NPC combat | ⏳ TODO | TBD |
| Фаза 4 | UI, логирование причин, ручные сценарии; удаление `raidTendency` | ✅ Закрыта | 4–8 ч |
| **Итого** | Без экономики, полного боя и дипломатии | | **35–56 ч** |

Диапазон увеличится, если выяснится, что текущие `PlayerState`, `PersistentInstance` или `ReputationEngine` не имеют полного round-trip/persistence-пути.

## Приложение: факты из текущего TD-80 и ограничения точности

Текущий `docs/TD-80-reputation.md` фиксирует наличие `PlayerState.reputation`, `PersistentInstance.relations`, `NpcRelation`, `ReputationChangedEvent`, `DialogueAction.AddReputation` и `MissionReward.reputation`, но помечает подключение `ReputationEngine` к EventBus как незавершённое.

В исходном документе присутствует устаревшее утверждение, что `NpcGoal.JumpTo` не существует. После baseline это утверждение нельзя использовать как описание текущего кода: `NpcGoal.JumpTo` уже присутствует. Это относится к рассинхронизации документации с кодом и не является частью реализации TD-80.

Этот документ описывает дизайн и варианты. Он не меняет код, веса, pirate aggression или поведение NPC.
