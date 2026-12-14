# TD-238: План развития `:input-actions` и `oncraft.ui-document` по итогам исследования

Дата: 2026-12-14. Источник данных: [GITHUB-RESEARCH-UI-INPUT.md](GITHUB-RESEARCH-UI-INPUT.md)
(19 проектов, этапы 1–4). Статус: T1–T8 выполнены в объёме ниже; per-row style classes и
mouse acceleration остаются отдельным follow-up.

## 1. Назначение

Перевести выводы исследования open-source игр и движков (UI и управление)
в конкретные задачи развития `:input-actions` и `oncraft.ui-document`.
Каждая задача ссылается на источник-референс и на проверенное текущее
состояние кода (проверено чтением `input-actions/src/main/kotlin/org/oncraft/input/`
и `docs/UI-DOCUMENT.md`, 2026-12-14).

## 2. Текущее состояние (проверено по коду)

### `:input-actions` (19 main-классов, 18 тестовых файлов)

- Версионированный JSON: `oncraft.input-map` **v4**, `oncraft.input-profile` **v2**
  (sparse overrides, canonical order, stable error codes).
- `InputControl`: логические имена (`key:W`, `mouse:Left`, `pad:South`,
  `axis:LeftTrigger`, `stick:Left:x`) плюс layout-independent
  `physical:KeyW` (`InputControl.PhysicalKey`); адаптеры транслируют
  winit/LWJGL/Compose.
- `ActionBinding`: `scale` / `deadZone` / `invert` / optional `ramp`,
  `slot`/`kind`, валидация.
- `Chord`/`ChordBinding` и N-арные `ChordSpec` с optional `primary`;
  canonical порядок по `stableId`; активный spec подавляет одиночные
  биндинги своих контролов.
- `InputContext`: `priority` (GAMEPLAY=0, HUD=100, MENU=1000, MODAL=2000),
  `enabledByDefault`, стек `pushContexts`/`popContexts` и runtime
  `predicate`, детерминированный порядок (priority desc → id).
- `InputDiagnostics`: runtime-снимок; `InputMap.findConflicts()` и
  `InputProfile.applyTo(..., ConflictResolver)` дают статическую детекцию
  и разрешение конфликтов.
- `InputMap.bindingsFor`/`actionsUsing`/`currentBindingFor` — запросы для
  UI/HUD без обхода всей карты.
- Конфигурация: `InputSettingsStore`; тесты: remap, integration, conflict,
  context stack/predicate, chord specs, physical keys, ramp, fixtures.

### `oncraft.ui-document` v2 (`docs/UI-DOCUMENT.md`)

- JSON-схема: `format`/`version`/`themes`/`screens[].theme`/
  `screens[].windows[].rows[]`; data-binding `{{...}}`;
  `action { id, payload }`; `tooltip`.
- Загрузчик: `render-client-rs/crates/native/src/ui.rs`;
  примитивы: `crates/wgpu-renderer/src/overlay.rs`.
- Palette themes v2 (ink/muted/accent/warning/raised/panel/line/imageLine/
  tooltipBg) и `screen.theme`; per-row style classes, шрифты и отступы
  пока не реализованы. Якоря статические (`top-right` и т.п.).

## 3. Гэпы (сводка)

| # | Гэп | Источник-референс |
|---|---|---|
| G1 | Нет детекции/авто-устранения конфликтов привязок | Warzone §17; leafwing `clashing_inputs` |
| G2 | Контексты без стека push/pop и предикатов | Warzone §17 `ContextManager` |
| G3 | Аккорды только бинарные, нет модификаторов | Egregoria §15 (trie); Warzone §17 `KeyCombination` |
| G4 | Нет слотов и типов привязок (FIXED/HIDDEN) | Warzone §17 `keyconfig` |
| G5 | Нет physical (скан-код) маппинга | Egregoria §15; Bevy §18 |
| G6 | Нет API «какая привязка сейчас активна» для UI/HUD | Warzone §17 `findCurrentMapping` |
| G7 | `ui-document`: нет тем/стилей, статические якоря | ETEngine §16 (RML, MIT); RobustToolbox §7 (XAML→IL) |

## 4. Задачи

### T1 (P1). Статическая детекция и разрешение конфликтов — G1

**Сейчас:** `InputMapConfig.validate()` отклоняет только точные дубликаты
и неизвестные контексты; fan-out (один контрол → несколько экшенов) —
это on-фича. Неотличимы реальные конфликты: переназначение клавиши,
занятой chord-комбинацией; одинаковый приоритет контекстов.

**Предложение:**
- `InputMap.findConflicts(): List<InputConflict>` — чистая функция,
  детерминированный порядок; описывает конфликт (context, control,
  actions, причина).
- `InputProfile.applyTo(map, resolve: ConflictResolver)` — при
  ребиндинге conflicting-старые привязки удаляются/переопределяются
  по策略 (Warzone `removeConflicting` — аналог).
- Тесты: `InputMapConflictTest` (golden-вывод как у `InputDiagnostics`).

**Референсы:** Warzone §17 (`findConflicting`/`removeConflicting`),
leafwing `clashing_inputs.rs`. **Лицензия:** clean-room (GPL / Apache).

**Статус: выполнено** (2026-12-14). Реализовано: `InputConflict.kt`
(`InputConflictKind` AMBIGUOUS_CONTROL/CHORD_OVERLAP, `ConflictResolution`
REPLACE/REJECT, `ConflictResolver`), `InputMap.findConflicts()`,
`InputErrorCode.CONFLICT`, overload `InputProfile.applyTo(config, resolver)`
с каноническим порядком разрешения. Отклонение от плана: оси exempt от
AMBIGUOUS_CONTROL (dual-rail stick в дефолтной карте легален); тесты —
`InputMapConflictTest`. Документация: INPUT-ACTIONS.md §10, INPUT-MAP.md.

### T2 (P2). Стек состояний контекстов + предикаты — G2

**Статус: выполнено** (2026-12-14). Реализовано: `ContextSnapshot` +
`InputActions.pushContexts()`/`popContexts(snapshot)` (снимок явного
состава включённых контекстов, вкладываемый); `InputContext.predicate:
(InputFrame) -> Boolean` — runtime-активация выключенного контекста по
условию на кадре, явное включение приоритетнее. Предикат не сериализуется,
v1-схема не менялась. Тесты: `InputContextStackTest`,
`InputContextPredicateTest`. Документация: INPUT-ACTIONS.md §5, INPUT-MAP.md.

**Сейчас:** контексты включаются/выключаются императивно; вложенные
состояния (меню поверх gameplay поверх HUD) требуют ручного порядка.

**Предложение:**
- `InputContexts.push(): ContextSnapshot` / `pop(snapshot)` — снимок
  состояний всех контекстов (Warzone `ContextManager::pushState/popState`).
- `InputContext.predicate: (InputFrame) -> Boolean` для
  PRIORITIZED-без-ACTIVE (Warzone `PriorityCondition`; пример — RADAR).
- Обратная совместимость: v1-схема не меняется (предикат — runtime,
  не JSON; либо v2 при необходимости персиста).

**Референсы:** Warzone §17; RobustToolbox §7 (deferred-переключение —
подтверждение, что реентрантность реальна). **Лицензия:** clean-room.

### T3 (P2). N-арные аккорды и модификаторная семантика — G3

**Сейчас:** `Chord(first, second)` — ровно два контрола, только кнопки.

**Предложение:**
- `ChordSpec(controls: List<InputControl>, modifiersFirst: Boolean)` —
  n-арная комбинация; матчинг через префиксное дерево (trie) за O(n)
  вместо перебора (Egregoria `InputTree`).
- Валидация «ровно один primary» (Egregoria `is_valid`) — отлов
  некорректных комбинаций при загрузке.
- Сохранить текущий `Chord` как частный случай; schema: новое
  необязательное поле `chordSpecs` или версия v2 — **решить до
  реализации** (AGENTS.md: обратная совместимость JSON).

**Референсы:** Egregoria §15; Warzone §17 (`KeyCombination` =
meta+input+action); Bevy §18 (`clear_just_pressed` — явный API для
«одна система реагирует»). **Лицензия:** clean-room; Bevy — можно код.

**Статус: выполнено** (2026-12-14). Реализовано: `ChordSpec.kt`
(`ChordSpec(controls, primary)` — ≥2 различных кнопочных контрола,
опциональный primary; `ChordSpecBinding`/`ScopedChordSpecBinding`),
builder `bindChordSpec`, unified-детекция дублей (ключ = sorted control
set + primary), рантайм-матчинг в `InputActions.resolveContributions`
с подавлением individual-привязок и **primary-edge** семантикой
(`wasPressed` только при свежем нажатии primary на этом тике;
завершение спек не-primary контролом не даёт edge). Schema: bump
`oncraft.input-map` до **v3** (опциональное поле `chordSpecs`; v1/v2
читаются; на момент T3 writer писал v3, после T5 — v4); Rust-парсер (`input_map.rs`) принимает
v1–v4. Отклонения от плана: вместо префиксного trie — прямой матчинг
(спек мало, O(n·k) достаточно); вместо `modifiersFirst` — явный
`primary`; бинарный `Chord` сохранён как частный случай с общей
детекцией дублей. Тесты: `ChordSpecTest`, `ChordSpecActionsTest`,
расширения `InputMapTest`/`InputMapConfigTest`/`InputMapConflictTest`/
`InputSettingsStoreTest`. Документация: INPUT-ACTIONS.md §9,
INPUT-MAP.md, INPUT-MAP-NATIVE.md.

### T4 (P2). Слоты и типы привязок — G4

**Статус: выполнено** (2026-12-14). Реализовано: `BindingSlot`/`BindingKind`
в `ActionBinding`; schema `oncraft.input-map` v2 (nullable `slot`/`kind`,
v1 читается с дефолтами PRIMARY/ASSIGNABLE); FIXED-семантика в
`InputProfile.applyTo`/`InputMap.rebind`/`removeBinding` (код
`InputErrorCode.FIXED_BINDING`); HIDDEN — метаданные для UI. Тесты —
`InputBindingSlotsTest`. Документация: INPUT-ACTIONS.md, INPUT-MAP.md.

**Сейчас:** профиль заменяет весь набор привязок экшена; нет понятий
«нельзя переназначить» (например, `Escape` всегда закрывает модал).

**Предложение:**
- `BindingSlot { PRIMARY, SECONDARY, GAMEPAD }` — ролевые слоты
  (Warzone `KeyMappingSlot`).
- `BindingKind { ASSIGNABLE, FIXED, HIDDEN }` — видимость и
  переназначаемость (Warzone `KeyMappingType`); FIXED игнорирует
  profile-override; HIDDEN скрыт из UI настроек.
- Schema: `oncraft.input-map` v2 (поле `kind`/`slot` в binding).

**Референс:** Warzone §17. **Лицензия:** clean-room.

### T5 (P3). Physical + logical маппинг — G5

**Статус: выполнено** (2026-12-14). Добавлен `InputControl.PhysicalKey(code)` (W3C
`KeyboardEvent.code`), JSON device `physicalKey` в schema v4, native-парсер и
`ActionResolver::on_physical_key`; окно передаёт физический слой вместе с логическим.
Физическая привязка выигрывает у логической `Key` для того же action в том же контексте.
Осталось: UI ребиндинга в native inspector и скан-коды платформ, которые не отдают W3C code.

**Сейчас:** только логические имена; раскладка-зависимые биндинги
(например, `Z`/`W` на AZERTY) ломаются.

**Предложение:**
- `InputControl.Scancode(code: Int)` (или поле `physical` в
  `InputControl.Key`) — привязка по скан-коду, раскладка-независимая
  (Egregoria `KeyScan`; Bevy `ButtonInput<KeyCode>` vs `<Key>`).
- Адаптеры (native/LWJGL/Compose) заполняют оба слоя; resolver
  предпочитает physical при наличии.

**Референсы:** Egregoria §15; Bevy §18. **Лицензия:** clean-room;
Bevy — можно код.

### T6 (P3). API активных привязок для UI/HUD — G6

**Статус: выполнено** (2026-12-14). `InputMap.bindingsFor(control)` возвращает
`ScopedActionBinding` в каноническом порядке, `actionsUsing(control)` — уникальные
action id с учётом прямых привязок, chords и chord specs, `currentBindingFor(control)` —
первую прямую привязку (высший приоритет контекста, затем action id). Тесты:
`InputMapQueryTest`. Осталось: подключить запросы к экрану настроек.

**Сейчас:** `InputDiagnostics` — runtime-снимок; нет запроса
«какая привязка/control сейчас под курсором/выбран в настройках».

**Предложение:**
- `InputMap.currentBindingFor(control): ActionBinding?` и
  `actionsUsing(control): List<ActionId>` — чистые запросы.
- Использование: экран настройки привязок (ui-desktop), in-game
  подсказки (связка с LTR `ControlsHelp`, см. §1 исследования).

**Референс:** Warzone §17 (`findCurrentMapping`). **Лицензия:** clean-room.

### T7 (P3). `ui-document` v2: стили и темы — G7

**Статус: выполнено в объёме palette themes** (2026-12-14). `oncraft.ui-document` v2
принимает `themes` (ink/muted/accent/warning/raised/panel/line/imageLine/tooltipBg) и
`screen.theme`; v1 читается с встроенной палитрой. Неизвестная тема и неверный цвет
отклоняются. Осталось отдельным follow-up: per-row style classes, шрифты и отступы —
это требует макета B8 и нового UI-слоя, а не только палитры.

**Сейчас:** v1 без стилей; каждый window сам описывает вид.

**Предложение:**
- Секция `styles`/`themes` в документе (id → свойства: цвет, шрифт,
  отступы), ссылка `style: <id>` на rows/windows.
- Референсы: ETEngine §16 — **RML-документ как ассет, MIT — можно
  смотреть код напрямую** (жизненный цикл `GuiDocumentAsset`);
  RobustToolbox §7 — XAML→IL (декларативные стили вместо хардкода).
- Правило AGENTS.md: сначала автономный HTML-макет в
  `ui-web/prototypes/` (эталон B8), затем перенос.

### T8 (P3). Analog key ramp и разделение кривых accel — (Daemon, BSD)

**Статус: ramp выполнен; mouse accel — follow-up** (2026-12-14). `ActionBinding.ramp`
умножает button-вклад на `min(1, heldTicks * ramp)`, `ControlState.heldTicks` доступен
резолверу, JSON schema v4 пишет optional `ramp`. Тесты:
`InputPhysicalKeyTest` и `InputActionsTest`. `MouseAccelStyle`/offset пока не
подключены: в `InputFrame` нет mouse-delta канала, поэтому это отдельная задача
адаптера, а не поле привязки.

**Сейчас:** `ActionBinding` не имеет ramp для клавиатуры и стилей
mouse acceleration.

**Предложение:**
- `ActionBinding.ramp: Float?` — плавное нарастание value при удержании
  клавиши (Daemon `CL_KeyState`, 0..255) — для корабельного полёта.
- `MouseAccelStyle { QUADRATIC, EXPONENTIAL }` + offset (Daemon
  `cl_mouseAccelStyle`).
- **Лицензия: BSD-3-Clause — можно заимствовать код с атрибуцией**
  (`daemon/src/engine/client/cl_input.cpp`).

## 5. Ограничения (AGENTS.md)

1. Детерминизм: никаких wall clock / `kotlin.random` / hash-order в
   resolver-пути; все списки — canonical order (как в текущем модуле).
2. Обратная совместимость JSON: v1 остаётся валидной; новые поля —
   следующая версия схемы (v2 — слоты/типы, v3 — chord specs) или
   optional-расширения (как chords сейчас).
3. Каждая задача — отдельный PR; независимые изменения не смешивать
   (правило 4).
4. UI-изменения (T7) — сначала HTML-макет, затем Compose/native.
5. Тесты: `./gradlew :input-actions:test` после каждого шага;
   golden-формат как у `InputDiagnostics.toText()`.

## 6. Вне объёма

- dxx-rebirth (исключён: лицензия, §19 исследования).
- Прямое копирование GPL-кода (Warzone, Egregoria, STK, OpenRA,
  Endless Sky, FlightGear, ранний RobustToolbox) — только clean-room.
- Сетевой transport-слой ввода (CommandGate остаётся как есть;
  SubTick/sequence — отдельная задача, если понадобится).

## 7. Порядок работ

T1 → T4 → T2 → T3 → T5 → T6 → T7 → T8.

T1/T4 первыми: дают безопасный ребиндинг (T4 — FIXED для Escape и
прочих критичных клавиш) и foundational-детекцию для остальных.