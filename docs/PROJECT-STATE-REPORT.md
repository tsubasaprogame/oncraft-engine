# PROJECT STATE REPORT — OnCraft

> **Статус на 2026-11-02: исторический документ.** Это снимок аудита NPC AI
> на 2026-10-08, до TD-79c, TD-80, TD-81-utility-ai, отделения рендера и
> ещё 20+ коммитов. Часть перечисленных долгов закрыта по коду (проверять по
> `docs/TD-REGISTRY.md`), часть — нет. Актуальное состояние — `AI_CONTEXT.md`
> и `docs/render-acceptance.md`; статусы TD — только `docs/TD-REGISTRY.md`.
> Не использовать этот файл как источник текущего состояния.

Дата аудита: 2026-10-08  
Объект: текущее состояние NPC AI / живого мира после TD-78, TD-79 и TD-81.  
Метод: чтение Git-истории, рабочего diff, исходников, контента и проектной документации. Код не изменялся.

## 1. Резюме

- Базовый цикл NPC реализован: корабль создаётся в ангаре, вылетает, получает цель Utility AI, может вернуться в ангар и снова перейти в цикл ожидания/вылета.
- Utility AI работает как `score × role weight → argmax` с гистерезисом и ограничением частоты пересчёта.
- Торговля, бегство, преследование и патруль представлены отдельными considerations; `DEFEND` остаётся заглушкой.
- Единый источник враждебности — `FactionRegistry.isHostile`, но персональная репутация, HP/урон и риск маршрута в решения NPC пока не подключены.
- После pirate MVP появились преследование и бегство; после TD-81 добавились фиксированная Landing Zone и закреплённые цели бегства.
- Незакоммиченный diff существенно меняет поведение Landing/Flee/Takeoff и пока не является зафиксированным baseline.
- Объективно подтверждённые архитектурные проблемы: обработчик Landing не перепроверяет расстояние, `arrivalTick` транзита не читается, часть fallback-веток выбирает случайные точки, а данные контекста для важных решений отсутствуют.
- «Толпы пиратов» и хаотичное движение торговцев как единый runtime-эффект по одному коду не доказываются; причинные факторы перечислены ниже отдельно от гипотез.

## 2. Архитектура NPC AI (текущая)

### Utility AI

`NpcBehavior.update` получает состояние NPC, применяет throttling и строит `NpcContext`, после чего передаёт решение в `NpcBrain`. Для `TravelTo` пересчёт выполняется чаще (каждые 5 тиков), для остальных целей — примерно каждые 15 тиков. При смене цели записываются `goal` и `phaseStartTick`; `isFleeing` синхронизируется с `FleeFrom`.

`NpcBrain.decide` рассматривает considerations в порядке `Trade`, `Flee`, `Pursue`, `Patrol`, `Defend`, `Idle`. Для каждой активной consideration вычисляется:

```text
итоговый score = consideration.score(context) × RoleWeights[role, consideration]
выбор = argmax(итоговый score)
```

Затем применяется гистерезис около `0.1`: если текущая цель ещё близка по оценке, Brain предлагает продолжить её. При полном отсутствии активных вариантов используется Idle.

Фактическая деталь: comparator использует `thenByDescending { ordinal }`, хотя комментарий описывает приоритет меньшего ordinal. При равных оценках фактический порядок поэтому отличается от документированного.

### Considerations

| Consideration | Текущее поведение | Статус |
|---|---|---|
| `TradeConsideration` | Выбирает объект из hangar-пула, ведёт через `TravelTo`, в Landing Zone превращает цель в `DockAt`, затем используется цикл Landing/WaitAt | Реализована, но выбор цели случайный и не учитывает риск/груз/репутацию |
| `FleeConsideration` | При угрозе и достаточном `raidTendency` выбирает jump point, станцию или медленную планету; цель сохраняется в `FleeFrom` | Реализована; часть актуальной логики ещё незакоммичена |
| `PursueConsideration` | Для пиратов выбирает одинокого торговца в радиусе преследования; после catch ставит `WaitAt` с cooldown | Реализована, фактическая атака/capture не выполняется |
| `PatrolConsideration` | Всегда возвращает score `1.0`, создаёт 3–5 случайных waypoint | Реализована, но score не зависит от угрозы |
| `Defend` | Score `0`, proposal отсутствует | Заглушка |
| `Idle` | Score/proposal fallback для простоя | Fallback |

Пороговые значения, найденные в коде: `SCAN_RADIUS = 300`, `THREAT_RADIUS = 200`, `CATCH_DISTANCE = 50`, `CATCH_COOLDOWN = 60`, `JUMP_PREFER_RADIUS = 800`, `LANDING_ZONE_RADIUS = 80`. Часть этих констант находится непосредственно в considerations, а не централизована в `NpcAiMath`.

### RoleWeights

Веса являются хардкодными и прямо помечены как черновые:

| Роль | Trade | Flee | Pursue | Patrol | Defend | Idle |
|---|---:|---:|---:|---:|---:|---:|
| `TRADER` | 1.0 | .8 | .1 | .2 | 0 | .3 |
| `PIRATE` | .2 | .4 | 1.0 | 0 | 0 | .2 |
| `PATROL` | 0 | .3 | .5 | .6 | 1.0 | .2 |
| `CIVILIAN` | .3 | 1.0 | 0 | 0 | 0 | .8 |
| `ALLY` | .2 | .6 | .4 | .2 | .8 | .3 |
| `RANGER` | .5 | .5 | .5 | .4 | .3 | .3 |

Следствие, непосредственно видимое из формул: у `PATROL` постоянный Patrol-score `1.0 × .6 = .6`, а Flee при score `.9` даёт `.27`; поэтому патруль может не реагировать на угрозу. Это не предположение о runtime, а результат текущих весов и score.

### Stateful-обвязка

- `NpcBehavior`: throttling пересчёта.
- `NpcState`: `goal`, `lastWaypointGoal`, `phaseStartTick`, `raidTendency`, `isFleeing`, `cargo`, `credits`, `homeObjectId`, `busyUntilTick`.
- `SystemSession`: переходы фаз Landing/Takeoff, остановка автопилота, сохранение/восстановление локации.
- `PursueConsideration`: cooldown через `WaitAt("__pirate_wait__", tick + 60)`.
- В текущем `NpcState` отдельного `TAKEOFF_COOLDOWN` не найдено.
- `NpcBrainLog`: глобально включённое диагностическое логирование top-3; выводит в stdout или Volatile sink. `debugEnabled`/логирование имеют глобальное изменяемое состояние.

## 3. Жизненный цикл NPC (текущий)

```text
InHangar + WaitInHangar
        │ untilTick expired
        ▼
Takeoff
        │ successful spawn
        ▼
InSystem + TravelTo / Patrol / Idle / Pursue / FleeFrom
        │
        ├─ TravelTo/FleeFrom reaches target zone
        │       ▼
        │   DockAt → Landing
        │       ▼ untilTick
        │   InHangar + WaitInHangar
        │
        ├─ FleeFrom reaches jump point
        │       ▼
        │   JumpTo → InTransit
        │       ▼ on later system population
        │   InSystem in target system
        │
        └─ out-of-bounds / jump-point transition
                ▼
            InTransit
```

### Spawn и Takeoff

`SystemSpawner.populateHangars` создаёт NPC для объектов типа `SPACEPORT` (по два ship blueprint на hangar). Начальная локация — `InHangar`, цель — `WaitInHangar`; `raidTendency` задаётся seeded-случайностью. При окончании ожидания выбирается ангар, корабль появляется возле объекта с радиусом `TAKEOFF_SPAWN_RADIUS = 120` в рабочем diff, после чего становится `InSystem`.

Если blueprint/entity/factory не разрешается, корабль не создаётся: NPC остаётся на retry-ветке либо после максимума попыток получает `DEAD`. Пустой пул целей может оставить NPC в ожидании.

### Landing Zone

В старом варианте порог зависел от скорости и времени анимации (`speed × HANGAR_LANDING_TICKS + margin`, минимум 50). Текущий рабочий diff заменяет его на фиксированный `LANDING_ZONE_RADIUS = 80`. Корабль должен исчезать/фиксироваться в зоне, не доходя до точных координат. `NpcNavigator` для `Landing` возвращает `null`, то есть автопилот отключается.

Переход к `DockAt` выполняется в consideration по расстоянию. Затем `SystemSession` фиксирует состояние, ждёт `untilTick`, удаляет корабль из пространства и сохраняет его в ангаре. Важная точка отказа: обработчик перехода Landing доверяет уже выбранной цели и времени, но не выполняет отдельную проверку расстояния. Поэтому stale/ошибочная цель может завершить Landing не в зоне.

### Jump и InTransit

`FleeConsideration` выбирает ближайший jump point в пределах поиска и сохраняет его как `FleeFrom(targetKind = JUMP, targetObjectId = ...)`. При приближении менее `JUMP_PREFER_RADIUS` возвращается `JumpTo`. `SystemSession` при нахождении корабля внутри радиуса jump point переводит инстанс в `InTransit`, указывает `arrivalTick` и удаляет корабль из текущей системы.

`SystemSpawner` при загрузке другой системы конвертирует `InTransit` в `InSystem`, выбирая локальную точку появления. Зафиксированный недостаток: `arrivalTick` вычисляется и хранится, но в пути восстановления фактически не проверяется; догоняющей симуляции нет. Для fallback после выхода за границы карта выбирается случайный jump point, а при отсутствии позиции возможен fallback в центр карты.

## 4. Что изменилось после пиратов

### Подтверждённая последовательность Git

- `95a8fbd` — pirate MVP: `raidTendency`, `Pursue`, flee торговца, радиусы scan/threat/catch.
- `ce7983f` — исправления pirate MVP и flee-to-hangar.
- `0845c97` — каркас Utility AI (`NpcContext`, `Consideration`, `NpcBrain`, `RoleWeights`).
- `94ce9ea` — Trade/Flee considerations.
- `42f060d` — Pursue для `PIRATE`.
- `75eb6b4` — завершение Utility AI и удаление legacy `decide*`.
- `a17a35d` — Step B: снят gate `raidTendency`, все пираты стали одинаково агрессивными.
- `1ceb84e` — gate `raidTendency` восстановлен, поскольку Step B оказался слишком агрессивным до репутации.
- `24706c1` — исправления flee/pursue и escape через jump point.
- `fb315de` — `FleeFrom.targetObjectId` и `targetKind`, чтобы не садиться на случайный ангар.
- `9184001` — тестовое ожидание изменено с 150 на 80.

### Незакоммиченные изменения, влияющие на AI

Изменены: `NpcNavigator.kt`, `FleeConsideration.kt`, `NpcAiMath.kt`, `TradeConsideration.kt`, `SystemSession.kt`, `StarSystem.kt` и связанные тесты/документ диагностики.

Основные изменения:

1. Фиксированный радиус Landing `80` вместо динамического порога.
2. `TAKEOFF_SPAWN_RADIUS = 120` и seeded-spawn вне зоны посадки.
3. `FleeFrom` теперь продолжает движение к конкретной сохранённой цели.
4. У jump-цели переход в `JumpTo` выполняется уже при приближении к jump point.
5. Для hangar-цели переход в `DockAt` выполняется при расстоянии менее 80.
6. Landing останавливает автопилот и возвращает `null` waypoint.
7. В тестах изменены ожидаемые расстояния и добавлены сценарии станций, быстрых/медленных лун и отсутствия valid hangar.

### Причинно-следственная оценка

- Снятие `raidTendency` gate точно увеличивало долю одновременно преследующих пиратов; затем оно было отменено коммитом `1ceb84e`. В текущей ветке `Pursue` снова зависит от `raidTendency >= 0.5`.
- `targetObjectId/targetKind` исправляют доказанный дефект посадки на случайный ангар, но усложняют state machine и добавляют ветки target-specific переходов.
- Радиус 80 меняет момент исчезновения/докинга по сравнению с прежними 150 и старым динамическим порогом. Само по себе это подтверждённое изменение поведения, но связь с «толпами» без runtime-репродукции не доказана.
- Cooldown после catch равен 60 и предотвращает мгновенный возврат к той же цели; точный commit, в котором значение стало 60, в просмотренном диапазоне истории не установлен.
- Документ `docs/TD-81-landing-zone-debug.md` фиксирует прежний дефект случайной посадки и гипотезу цикла Takeoff ↔ Landing, но диагностический документ не является доказательством полной runtime-причины.

Регрессий тестов в рамках этого аудита не запускалось. Из Git видно, что тестовые ожидания были обновлены под новый радиус; фактический результат полного test run не установлен.

## 5. Отсутствующие данные

### `NpcContext`

Заполняются: собственный ship/state/role, система и `SystemState`, список nearby alive ships, tick, current goal, `cargo` и `credits` из `NpcState`, callback враждебности и optional registry.

Не заполнены или неполны:

- `hp` — `null` по умолчанию; runtime hull/shield не используются в Utility AI.
- `reputation` — пустая `Map`.
- `NpcState` не содержит отдельного HP/shield/урона.
- `cargo` и `credits` существуют, но пока не участвуют в оценке Trade/Flee.
- При отсутствии `isHostile` callback hostile считается `false`.
- При отсутствии registry роли соседей могут быть неизвестны/fallback-нуты.

Из-за этого не реализованы решения «долетит ли торговец до ангара», «ценен ли груз», «опасна ли система по репутации», «может ли корабль продолжать бой».

### Репутация и экономика

`PlayerState.reputation`, `PersistentInstance.relations`, `NpcRelation`, `ReputationEngine` и события репутации существуют как точки расширения. По `docs/TD-80-reputation.md`, ReputationEngine ещё не подключён к EventBus как полноценная runtime-механика. Per-pirate aggression через репутацию — задел, не реализованная часть решения.

## 6. Конфигурация и контент

### Factions

Файлы находятся в `content/factions/*.json`. Например, `content/factions/pirates.json` содержит:

- id `pirates`;
- `hostileTo`: `federation`, `traders`, `player`;
- `aiProfile`: `pirate_aggressive`;
- starting reputation `-10`.

Также присутствуют `corsairs`, `federation`, `independents`, `neutral`, `patrol`, `player`, `traders`. Единый runtime-источник hostile — `FactionRegistry`.

### AI profiles

Файлы находятся в `content/ai_profiles/`: `default`, `corsair_calculated`, `federation_elite`, `patrol_disciplined`, `pirate_aggressive`, `trader_cautious`. Они являются профилями боевого/корабельного AI; текущие Utility AI `RoleWeights` остаются хардкодными и напрямую из этих JSON не конфигурируются.

### Системы

Файлы находятся в `content/systems/*.json`: `sol`, `alpha_centauri`, `blackwater`, `ironhold`, `sirius`, `tau_ceti`. В `sol.json` есть jump points `jp_ac`, `jp_sirius`, `jp_ironhold` с `targetSystemId`, координатами и радиусом 20. SPACEPORT-объекты находятся в facilities планет/лун: в Sol, например, `earth_spaceport`, `luna_spaceport`, `phobos_spaceport`, `deimos_spaceport`, а также порты спутников Jupiter.

Системы содержат орбиты планет/лун (`periodTicks`, радиус, фаза), stations и jump points. Эти данные используются для moving targets и выбора точек перехода. Валидность всех шести JSON по отдельности в рамках этого read-only аудита не прогонялась.

## 7. Долги и TODO

### NPC/AI

- Per-pirate aggression через reputation не реализована.
- `NpcContext.reputation` не заполняется.
- HP/shield/урон не включены в Utility AI; бой в `Pursue` не наносит урон и не создаёт полноценный capture/attack flow.
- `TradeConsideration` выбирает цели без риска, стоимости груза и репутации.
- `DefendConsideration` — score 0/stub.
- `RoleWeights` черновые и не вынесены в конфигурацию.
- `arrivalTick` не участвует в полноценной догоняющей симуляции.
- Landing transition доверяет состоянию goal без handler-side distance guard.
- Случайные jump/hangar fallback и fallback в центр карты могут делать трафик непредсказуемым.
- При пустом пуле целей NPC может застрять в ожидании.
- `NpcGoal.JumpTo` уже есть в коде, но раздел 5 незакоммиченного `docs/TD-80-reputation.md` утверждает обратное — документация рассинхронизирована с кодом.
- Патрульный score постоянен и не учитывает threat; это может маскировать Flee для PATROL.
- Логирование включено по умолчанию и может быть шумным в tick-loop.

### Незакоммиченное состояние

`git status` на момент аудита:

```text
 M combat-model/src/main/kotlin/org/oncraft/combat/model/NpcNavigator.kt
 M combat-model/src/main/kotlin/org/oncraft/combat/model/ai/FleeConsideration.kt
 M combat-model/src/main/kotlin/org/oncraft/combat/model/ai/NpcAiMath.kt
 M combat-model/src/main/kotlin/org/oncraft/combat/model/ai/TradeConsideration.kt
 M combat-model/src/test/kotlin/org/oncraft/combat/model/NpcNavigatorTest.kt
 M combat-model/src/test/kotlin/org/oncraft/combat/model/ai/TradeAndFleeConsiderationTest.kt
 M docs/TD-81-landing-zone-debug.md
 M slices-session/src/main/kotlin/org/oncraft/app/system/SystemSession.kt
 M slices-session/src/test/kotlin/org/oncraft/app/system/SystemSessionNpcEdgeCasesTest.kt
 M space-model/src/main/kotlin/org/oncraft/space/model/StarSystem.kt
 M ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt
?? docs/TD-80-reputation.md
```

Итого: 11 изменённых tracked-файлов и 1 новый файл. Diff: 415 добавлений, 209 удалений. Роль изменений `Main.kt` и части `StarSystem.kt` в NPC-хаосе из предоставленного diff не установлена.

## 8. Рекомендации (не реализовывать в рамках этого отчёта)

1. Сначала зафиксировать baseline: отделить и закоммитить/отложить Landing/Flee diff, прогнать целевые тесты и получить воспроизводимый runtime-log сценария «толпа пиратов / хаотичный торговец».
2. Затем завершить TD-80 reputation и единый источник персональной агрессии. Без этого балансировать долю pirate pursuit по одному `raidTendency` будет временной мерой.
3. После появления HP/урона, экономики и репутации возвращаться к TD-79c: чтение `arrivalTick`, межсистемная догоняющая симуляция и предсказуемые маршруты.
4. До появления этих данных не пытаться настраивать «умный маршрут» торговца: текущий `NpcContext` не может оценить риск, груз, состояние корпуса и ценность цели.
5. Отдельно проверить invariants переходов: handler-side proximity check для Landing, пустые target pools, корректность InTransit по `arrivalTick`, а также tie-break и веса PATROL/Flee.
6. Не менять одновременно pirate aggression, Landing Zone, transit и UI: текущий незакоммиченный diff смешивает несколько независимых причин и затрудняет доказательство регрессии.

### Неопределённость

В коде и истории подтверждены конкретные изменения и архитектурные пробелы, но отсутствуют достаточные runtime-логи/результат полного тестового прогона, чтобы строго утверждать, какой один фактор вызвал наблюдаемую «чёрную дыру баланса». Поэтому такие выводы в отчёте отмечены как изменения, риски или гипотезы, а не как доказанный единственный root cause.
