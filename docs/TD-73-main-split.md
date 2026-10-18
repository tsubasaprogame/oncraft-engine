# TD-73 — Разбиение Main.kt (God Object)

> **Статус (ревизия 2026-10-18):** ЧАСТИЧНО — `nav/`, `state/`, `dialogue/`, `input/` вынесены. Шаги 5-8 не сделаны: `Main.kt` всё ещё ~2200 строк.

Дата: 2026-10-07
Статус: **in progress** — шаги 1-4 сделаны, 5-8 остались
Связанные: TD-6c (slices), TD-63, TD-65, TD-74

## Сделано

| Шаг | Что | Коммит |
|---|---|---|
| 1 | Screen, AppState, TasksData, PlanetUiState, GalaxyLoadState → nav/ + state/ | `faf4227` |
| 2 | computeMissionDestination, missionNextSystem → missions/MissionRouting.kt | `1cd1734` |
| 3 | DialogueHost → dialogue/DialogueHost.kt | `c07ede9` |
| 4 | Сигналы ввода + KeyEventDispatcher → input/ | `9adbd2f` |

**Main.kt: 2253 → 1835 строк** (по состоянию на e7b5b33).

## Осталось

- Шаг 5 (загрузка галактики) — частично покрыт выносом состояний в TD-74 Шов 3
- Шаг 6 (обработчики кликов) — выполнено в рамках TD-74 (MapInputController)
- Шаг 7 (tick loop) — НЕ сделан
- Шаг 8 (роутинг экранов) — НЕ сделан

⚠️ Перед шагом 7 нужен `WorldScreenState` — иначе tick loop придётся выносить с ~15 параметрами и потом переделывать.

---

# TD-73 — исходный план (для истории)

Дата: 2026-10-07
Статус: design
Связанные: TD-6c (slices), TD-63, TD-65

## 0. Проблема

`ui-desktop/src/main/kotlin/org/oncraft/ui/desktop/Main.kt` — 2253 строки, 135 KB.

Одна композабельная функция `OnCraftApp` занимает **1832 строки** (81% файла),
строки 338-2170. Внутри неё:
- 4 состояния загрузки (`AppState`, `PlanetUiState`, `GalaxyLoadState`, `TasksData`)
- 11+ `remember`-состояний UI
- 17 `LaunchedEffect` (от клавиатуры до тика мира)
- tick loop с логикой мира, боя, посадки, автопаузы
- обработчики кликов по карте (`onWorldClick`, `onWorldDoubleClick`)
- роутинг по всем экранам (`when (screen)`)

**Следствия:**
- Правка любой фичи требует понимания 2000 строк контекста
- GigaCode не может править файл целиком (кириллица + размер) — только точечно
- Ревью диффа невозможно: любой PR трогает тот же файл
- Состояния не изолированы: `paused`, `timeScale`, `autoContinue` видны всему

## 1. Что уже есть (не дублировать)

В проекте **уже есть** slices-архитектура (`:slices-*`, TD-6c) и она работает.
`Main.kt` — это **UI-слой**, а не движок. Его нельзя «вынести в слайс» —
он потребляет слайсы.

Рядом уже вынесены и служат образцом:
- `SystemMapView.kt` (1709 строк) — карта
- `PlayerHud.kt` (275) — HUD
- `render/CameraState.kt`, `render/RenderState.kt` — рендер-состояние
- 15 экранов (`ShipScreen`, `MarketScreen`, `TasksScreen`, ...)

**Цель TD-73:** привести `Main.kt` к роли «тонкий роутер + сборка»,
как это уже сделано для остальных экранов.

## 2. Инвентаризация Main.kt

| Строки | Что | Тип | Куда |
|---|---|---|---|
| 1-70 | импорты | — | остаётся (сократится) |
| 71-79 | `spaceAbortSignal`, `cameraKeySignal` | top-level state | `input/InputSignals.kt` |
| 81-85 | `AppState` | модель | `state/AppState.kt` |
| 87-93 | `TasksData` | модель | `state/TasksData.kt` |
| 95-117 | `Screen` (sealed) | навигация | `nav/Screen.kt` |
| 119-123 | `PlanetUiState` | модель | `state/PlanetUiState.kt` |
| 125-129 | `GalaxyLoadState` | модель | `state/GalaxyLoadState.kt` |
| 131-223 | `main()` + `KeyEventDispatcher` | entry | `Main.kt` (остаётся) |
| 225-336 | `DialogueHost(...)` | компонент | `dialogue/DialogueHost.kt` |
| 338-2170 | `OnCraftApp` | **GOD OBJECT** | разбивается (см. §3) |
| 2172-2221 | `computeMissionDestination` | чистая функция | `missions/MissionRouting.kt` |
| 2223-2252 | `missionNextSystem` | чистая функция | `missions/MissionRouting.kt` |

**Итого выносится чисто (без правки логики): ~450 строк** (пункты, кроме `OnCraftApp`).

## 3. Разбор `OnCraftApp` (1832 строки)

Внутренние блоки, выявленные по коду:

| Блок | Строки (примерно) | Что делает | Кандидат |
|---|---|---|---|
| Состояния UI | 340-460 | `remember` ×11: `playerRefresh`, `renderState`, `cameraState`, `timeScale`, `paused`, снапшоты боя | `WorldScreenState` |
| Клавиатура | 364-465 | 5 `LaunchedEffect(Unit)`: Space, camera keys, abort | `input/KeyboardEffects.kt` |
| Загрузка галактики | 474-505 | `produceState` галактики + планет | `loading/GalaxyLoading.kt` |
| Tick loop | 626-820 | **ядро**: 194 строки — мир, бой, посадка, автопауза | `tick/WorldTickLoop.kt` |
| Auto-continue | 766-770 | авто-ходы | часть tick loop |
| Auto-land | 773-805 | анимация + посадка | `tick/LandingController.kt` |
| Клики по карте | ~1120-1230 | `onWorldClick` (флаг), `onWorldDoubleClick` | `input/WorldClickHandlers.kt` |
| Боевые колбэки | ~1240-1350 | target, waypoint, посадка из меню | `combat/CombatCallbacks.kt` |
| Прыжок | ~1045-1100 | `LaunchedEffect(gs)`, смена системы | `nav/JumpController.kt` |
| Роутинг | 1400-2170 | `when (screen)` + 12 экранов | `nav/ScreenRouter.kt` |

## 4. Порядок работ

**Правило: один шаг = один коммит. После каждого шага проект собирается,
тесты зелёные, игра работает.** Никаких «больших взрывов».

Порядок — от **чистого** (без изменения логики) к **сложному** (с изменением).

### Шаг 1. Модели состояния
Вынести 4 sealed-интерфейса и 1 data class:
- `Screen` → `nav/Screen.kt`
- `AppState` → `state/AppState.kt`
- `TasksData` → `state/TasksData.kt`
- `PlanetUiState` → `state/PlanetUiState.kt`
- `GalaxyLoadState` → `state/GalaxyLoadState.kt`

**Риск:** нулевой — это перемещение объявлений.
**Коммит:** `TD-73-1: extract screen and UI state models from Main.kt`
**Проверка:** компиляция + тесты.

### Шаг 2. Чистые функции миссий
- `computeMissionDestination` + `missionNextSystem` → `missions/MissionRouting.kt`

**Риск:** нулевой — это `private fun`, не зависят от Compose.
**Бонус:** их можно покрыть юнит-тестами (сейчас не покрыты).
**Коммит:** `TD-73-2: extract mission routing helpers`
**Проверка:** компиляция + тесты.

### Шаг 3. `DialogueHost`
- Строки 225-336 → `dialogue/DialogueHost.kt`

**Риск:** низкий — функция уже изолирована (принимает 13 параметров, ничего не замыкает).
**Коммит:** `TD-73-3: extract DialogueHost`
**Проверка:** компиляция + тесты + открыть диалог в игре.

### Шаг 4. Сигналы ввода
- `spaceAbortSignal`, `cameraKeySignal` → `input/InputSignals.kt`
- `KeyEventDispatcher` из `main()` → `input/KeyboardDispatcher.kt`

**Риск:** низкий. Сигналы — top-level `MutableStateFlow`, переносятся как есть.
**Внимание:** `main()` остаётся в `Main.kt`, но вызывает вынесенный dispatcher.
**Коммит:** `TD-73-4: extract keyboard input signals and dispatcher`
**Проверка:** Space, C/H/X/Z/F работают в игре.

### Шаг 5. Загрузка галактики
- `produceState` галактики, планет, задач → `loading/ContentLoading.kt`

**Риск:** средний — зависит от `root.content`, `root.domain`.
**Коммит:** `TD-73-5: extract content loading effects`
**Проверка:** галактика и планеты грузятся.

### Шаг 6. Обработчики кликов по карте
- `onWorldClick`, `onWorldDoubleClick` → `input/WorldClickHandlers.kt`
- Зависит от: `pendingLandId`, `combatWaypointSnapshot`, `autoContinue`, `paused`

**Риск:** средний — много замыканий на состояние. Потребует передать их
параметрами или через holder-класс.

**Коммит:** `TD-73-6: extract world click handlers`
**Проверка:** ЛКМ ставит флаг, ПКМ-меню работает.

### Шаг 7. Tick loop
- Строки 626-820 → `tick/WorldTickLoop.kt`
- Самый крупный и рискованный блок (194 строки ядра)

**Риск:** высокий. Внутри: мир, бой, посадка, автопауза, auto-continue.
**Тактика:** сначала вынести как `@Composable fun WorldTickLoop(...)` с явными
параметрами, не меняя логику. Потом (отдельно) оптимизировать.

**Коммит:** `TD-73-7: extract world tick loop`
**Проверка:** ходы идут, бой работает, посадка срабатывает.

### Шаг 8. Роутинг экранов
- `when (screen)` → `nav/ScreenRouter.kt`

**Риск:** средний — 12 веток, но они уже изолированы.
**Коммит:** `TD-73-8: extract screen router`
**Проверка:** все экраны открываются.

### Целевое состояние

`Main.kt` — **~250-350 строк**: `main()` + `OnCraftApp` как тонкая сборка.

## 5. Правила выполнения

1. **Один шаг — один коммит.** Не смешивать.
2. **После каждого шага — сборка + тесты.** Не коммитить красное.
3. **Не менять логику при выносе.** Только перемещение + проброс параметров.
   Если хочется поправить — отдельный TD.
4. **Не выносить два блока в один коммит.**
5. **Проверять playtest'ом** то, что вынес (после шагов 4-8).
6. **Файлы с кириллицей > 500 строк — править в IDE руками**, не GigaCode
   (правило проекта).

## 6. Что НЕ входит

- Переписывание логики (только перемещение)
- Разбиение `SystemMapView.kt` (1709) — отдельный TD, если понадобится
- Разбиение `ShipScreen.kt` (33 KB) — отдельный TD
- Изменение slices-архитектуры

## 7. Открытые вопросы

- `WorldScreenState` — делать holder-класс для 11 состояний UI или передавать
  параметрами? Параметрами честнее, но сигнатуры станут длинными.
- Tick loop зависит от ~15 переменных. Выносить как composable с параметрами
  или как класс-контроллер?
- Стоит ли завести `ui-desktop/.../system/` подсистему для карты системы
  (`SystemMapView` + HUD + tick + клики)?

## 8. Оценка

| Шаг | Оценка |
|---|---|
| 1. Модели | 30 мин |
| 2. Миссии | 20 мин |
| 3. DialogueHost | 30 мин |
| 4. Ввод | 40 мин |
| 5. Загрузка | 1 ч |
| 6. Клики | 1.5 ч |
| 7. Tick loop | 3-4 ч |
| 8. Роутинг | 2 ч |
| **Итого** | **~10-11 ч** (2-3 сессии) |

Шаги 1-4 — безопасные, можно делать подряд.
Шаги 5-8 — требуют playtest после каждого.
