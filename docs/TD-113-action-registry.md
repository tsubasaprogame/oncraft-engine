# TD-113 — Action Registry (UI-agnostic command bus)

> **Статус (ревизия 2026-10-18):** НЕ НАЧАТ — `class ActionRegistry` — 0, `interface GameAction` — 0. Есть только `QuestActionRegistry` (другая сущность, activity-система).

**Статус:** open
**Создан:** 2026-10-13
**Оценка:** 4-5 дней (5 фаз)
**Приоритет:** после TD-110, TD-82, TD-22 Ф2.4
**Триггер:** видео про multi-driver UI (mouse/keyboard/script/AI)

## Цель

Единая шина команд, которая **не знает про UI-фреймворк**.
Один Action — много драйверов: Compose GUI, CLI, тесты, HTTP, AI-агент, кооп-сеть.

**Ключевое требование:** если Compose Desktop будет заменён на другой UI
(JavaFX, Compose Multiplatform, web) — ядро не переписывается.
Драйверы меняются, Actions и Dispatcher — нет.

## Проблема сейчас

Два параллельных мира:
- GUI-колбэки в Main.kt: `onAccept = { missionId -> scope.launch { ... } }`.
- CLI-команды в QuestCli.kt: `combat.start`, `combat.ready` — своя реализация.

Они дублируются вручную. Тест UI — только через пользователя
(правило проекта). AI-агент не может управлять игрой.

## Архитектура

### Модули (новые)

    :action-model   ← Action (sealed), ActionResult, ActionError
    :action-engine  ← ActionDispatcher, ActionHandler, ActionRegistry

:action-model и :action-engine — чистые, без UI, без Jackson-специфики
кроме сериализации самих Action. Зависят только от :core.

### Зависимости (LayerRulesTest)

    :action-model   → :core
    :action-engine  → :action-model, :core
    :slices-root    → :action-engine (регистрация handlers)
    :ui-desktop     → :action-model, :action-engine (только dispatch)
    :ui-cli         → :action-model, :action-engine (только dispatch)

**Правило:** :ui-desktop и :ui-cli НЕ знают про :slices-domain напрямую.
Только через dispatch. Если понадобился прямой вызов — это ошибка архитектуры.

### Action — sealed data

    // :action-model
    sealed interface Action {
        // Combat
        data class CombatStart(val shipId: String) : Action
        data class CombatReady(val actorId: String) : Action
        data class CombatResolve(val ticks: Int) : Action
        data object CombatEnd : Action

        // Activities
        data class ActivityAccept(val activityId: String) : Action
        data class ActivityAbandon(val activityId: String) : Action
        data class ActivityTrack(val activityId: String) : Action

        // Navigation
        data class NavigateTo(val target: NavTarget) : Action

        // Ship
        data class ShipInstall(val slotIndex: Int, val moduleInstanceId: String) : Action
        data class ShipUninstall(val slotIndex: Int) : Action

        // Market
        data class MarketBuy(val facilityId: String, val offerId: String, val count: Int) : Action
        data class MarketSell(val facilityId: String, val offerId: String, val count: Int) : Action

        // ... и т.д.
    }

**Правила:**
- Action — **чистые данные**, immutable, сериализуемые (Jackson).
- Action не содержит лямбд, не содержит UI-типов (Compose, Color, Offset).
- Navigation target — свой sealed `NavTarget`, не Compose `Screen`.
- Именование: `<Domain><Verb>` — `CombatStart`, `ActivityAccept`, `MarketBuy`.

### Dispatcher

    // :action-engine
    class ActionDispatcher(
        private val registry: Map<KClass<out Action>, ActionHandler<*>>
    ) {
        suspend fun dispatch(action: Action): Result<ActionResult>
    }

    interface ActionHandler<A : Action> {
        suspend fun handle(action: A): Result<ActionResult>
    }

**Правила:**
- Dispatcher — **stateless**. Всё состояние в handler'ах.
- Один Action = один Handler. Коллизии — ошибка bootstrap.
- Result — существующий `:core.errors.Result`, не изобретаем.

### ActionResult

    sealed interface ActionResult {
        data object Ok : ActionResult
        data class State(val key: String, val value: JsonNode) : ActionResult
        data class Error(val message: String, val code: String) : ActionResult
    }

Result нужен, чтобы драйверы могли отреагировать (toast, stdout, test assertion).

## Драйверы

### GUI (Compose Desktop)

    // :ui-desktop
    onClick = {
        scope.launch {
            dispatcher.dispatch(Action.ActivityAccept(activityId))
        }
    }

Никакой логики в onClick. Если нужен UI-feedback — подписка на ActionResult
через State или EventBus.

**TestTags (опционально, Фаза 5):**
Каждая кнопка получает `Modifier.testTag("activity.accept")` — стабильный ID
для будущих UI-тестов. Не обязателен для Фаз 1-4.

### CLI

    // :ui-cli
    "activity.accept" -> dispatcher.dispatch(Action.ActivityAccept(args[0]))
    "combat.ready"    -> dispatcher.dispatch(Action.CombatReady(currentActorId))

CLI парсит строку → Action → dispatch. Ответ печатается в stdout.
Существующие команды (`combat.start`, `combat.ready`) становятся алиасами.

### Test

    // :action-engine/test
    dispatcher.dispatch(Action.ActivityAccept("bounty"))
    assertEquals(1, state.activeActivities.size)

Тест не трогает UI. Быстро, стабильно, воспроизводимо.

### HTTP / WebSocket (будущее, кооп)

    POST /action { "type": "CombatReady", "actorId": "p1" }
    → dispatcher.dispatch(...)

**Кооп-бонус:** Action сериализуем → клиент шлёт Action хосту → хост
dispatch'ит в единый мир. Сетевой контракт §7.13 (Resolve-then-render)
ложится сюда идеально.

### AI-агент (будущее)

LLM-агент читает Action list + state, генерирует Action, шлёт через
HTTP-bridge. Никакой GUI-автоматизации.

**Правило проекта:** AI подключаем к CLI/HTTP, не к Compose.
Compose Desktop плохо автоматизируется, CLI — стабильно.

## Что НЕ является Action

- Hover, drag, scroll, анимация.
- Косметика (цвет кнопки, размер шрифта).
- Внутренние UI-переходы без игрового смысла.

**Правило:** Action — это **игровая команда**, которая имела бы смысл
в CLI или в кооп-сети. Если бы её нельзя было отправить по сети — это
не Action, это UI-логика.

## Фазы работ

### Фаза 1 — инфраструктура + combat (1 день)
1. Модули `:action-model`, `:action-engine`.
2. `Action`, `ActionResult`, `ActionHandler`, `ActionDispatcher`.
3. Handlers для Combat (Start/Ready/Resolve/End).
4. Регистрация в `:slices-root`.
5. GUI: combat-кнопки → dispatch.
6. CLI: `combat.*` → dispatch.
7. Тест: 3-4 handler-теста.
Коммит: `feat: action registry + combat actions (TD-113 Phase 1)`

### Фаза 2 — activities + navigation (1 день)
1. `Action.ActivityAccept/Abandon/Track`.
2. `Action.NavigateTo(NavTarget)` — заменить `navigateTo(Screen)` в Main.kt.
3. `NavTarget` — свой sealed, не Compose Screen.
4. GUI: TasksScreen, ActivityDetailScreen → dispatch.
5. CLI: `activity.*` — новые команды.
Коммит: `feat: activities + navigation actions (TD-113 Phase 2)`

### Фаза 3 — ship + market (1 день)
1. `Action.ShipInstall/Uninstall/Move/Unlock`.
2. `Action.MarketBuy/Sell`.
3. GUI: ShipScreen, MarketScreen → dispatch.
4. CLI: `ship.*`, `market.*`.
Коммит: `feat: ship + market actions (TD-113 Phase 3)`

### Фаза 4 — CLI unification (0.5 дня)
1. Все существующие CLI-команды → Action.
2. Единый CommandParser → Action.
3. Удалить дублирующие handlers в QuestCli.
Коммит: `refactor: CLI unified through action dispatcher (TD-113 Phase 4)`

### Фаза 5 — TestTags + test-driver (0.5 дня, опционально)
1. TestTag для ключевых кнопок.
2. `:ui-desktop/test` — базовые smoke-тесты через dispatch.
3. (Не автоматизируем GUI, только dispatch + assert state.)
Коммит: `test: action-driven smoke tests (TD-113 Phase 5)`

## Риски

- **Main.kt 1835 строк.** Правки руками в IntelliJ, не промтом.
- **Конфликт с правилом «UI тестирует ТОЛЬКО пользователь».** Драйверы для
  тестов не автоматизируют GUI — они dispatch'ат Actions и проверяют state.
  Правило не нарушается. Зафиксировать в AI_CONTEXT.
- **Coupling.** :ui-desktop получает зависимость на :action-engine. LayerRulesTest
  должен разрешить это явно — добавить в allowed-deps.
- **Не всё Action.** Если начать Action'ить hover/drag — раздуется. Правило
  «если бы нельзя было отправить по сети — не Action» защищает.
- **Не спешить.** Делать после TD-110 (unify missions), иначе можно Action'ить
  legacy-код, который всё равно удаляется.

## Что НЕ входит

- HTTP/WebSocket bridge — отдельный TD-114 (когда дойдёт до коопа).
- AI-агент — отдельный TD (после HTTP).
- Полный переход всех кнопок на Action за один заход — 5 фаз.

## Проверка после каждой фазы

    .\gradlew.bat :action-model:compileKotlin
    .\gradlew.bat :action-engine:compileKotlin
    .\gradlew.bat :ui-desktop:compileKotlin
    .\gradlew.bat :app:installDist
    .\gradlew.bat test
    .\gradlew.bat :ui-desktop:run    # smoke test GUI

## Связи

- **Кооп (TD-35):** Action = сетевой контракт. Клиент → хост.
- **TD-110:** Action'ить только после удаления legacy Mission.
- **TD-36 (UI Blueprint):** ScreenBlueprint-секции тоже могут дёргать Actions.
- **Правило «UI тестирует пользователь»:** AI-драйвер через CLI, не GUI.
