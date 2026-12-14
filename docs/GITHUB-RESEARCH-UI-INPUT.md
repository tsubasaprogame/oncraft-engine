# Исследование open-source sci-fi проектов: UI и управление

Дата: 2026-12-14. Цель: найти проекты с лицензией, дружелюбной к коммерческому
использованию, и изучить их код с упором на UI и управление (ввод/контроллеры).
Метод: shallow-клоны (`--depth 1`) в `%TEMP%\opencode\gh-research\`, чтение
ключевых исходников, проверка лицензий по файлам LICENSE и заголовкам.

## Сводная таблица

| Проект | Стек | Лицензия | Коммерция | Ценность для OnCraft |
|---|---|---|---|---|
| Limit Theory Redux | Rust (движок `phx`) + LuaJIT | Apache-2.0 / MIT; оригинальный контент — Unlicense | ✅ | ⭐⭐⭐⭐⭐ |
| Endless Sky | C++ / SDL2-3 | GPL-3.0+ | ⚠️ только clean-room | ⭐⭐⭐⭐ (референс) |
| Destination Sol | Java / libGDX | Apache-2.0 | ✅ | ⭐⭐⭐ |
| Monohud | TypeScript / React | MIT | ✅ (можно копировать) | ⭐⭐⭐⭐ (для ui-web) |
| Elodin | Rust / Bevy+EGUI (полётное ПО дронов) | Apache-2.0 | ✅ | ⭐⭐ |
| Ore Infinium | Kotlin / libGDX / Artemis ECS | MIT | ✅ | ⭐ |
| Space Station 14 + RobustToolbox | C# / свой движок | MIT (код после 13.03.2019; ранний — GPLv3; ассеты CC BY-SA 3.0) | ✅ с оговоркой | ⭐⭐⭐⭐⭐ |
| thetawave | Rust / Bevy 0.14 | MIT | ✅ | ⭐⭐⭐ |
| leafwing-input-manager | Rust / Bevy (библиотека) | Apache-2.0 | ✅ | ⭐⭐⭐⭐ |
| OpenRA | C# / SAGE-ремейк (RTS) | GPL-3.0 | ⚠️ clean-room | ⭐⭐⭐⭐ |
| Daemon | C++ / Quake-3 lineage (FPS) | **BSD-3-Clause** ✅ | ✅ | ⭐⭐⭐⭐ |
| SuperTuxKart | C++ / Irrlicht (гонки) | GPL-3.0+ | ⚠️ clean-room | ⭐⭐⭐ |
| Hypersomnia | C++ / свой движок (top-down shooter) | AGPL-3.0 | ⚠️ clean-room | ⭐⭐⭐ |
| Egregoria | Rust / winit+egui (city builder) | GPL-3.0 | ⚠️ clean-room | ⭐⭐⭐⭐ |
| ETEngine | C++14 / RML+ImGui (space sim движок) | **MIT** ✅ | ✅ | ⭐⭐⭐ |
| Warzone 2100 | C++ (sci-fi RTS) | GPL-3.0+ | ⚠️ clean-room | ⭐⭐⭐⭐⭐ |
| Bevy input | Rust (движок, крейт `bevy_input`) | Apache-2.0 / MIT | ✅ | ⭐⭐⭐⭐ |
| dxx-rebirth | C++ (Descent-ремейк) | GPLv3 + Parallax exception | ⚠️ clean-room, low value | ⭐ |

---

## 1. Limit Theory Redux (детально)

**Архитектура:** гибрид Rust + LuaJIT. Движок `engine/lib/phx` (audio, input,
math, nav, physics, procgen, render, system, ui) компилируется в один объект
(LTO, `codegen-units=1`); FFI для LuaJIT автогенерируется (`lib/luajit-ffi-gen`).
Вся игровая логика, UI и ввод — Lua в `script/`. CLI: `ltr --entry-point script/Main.lua`.

### UI: HmGui — роутер в стиле Vue
`script/UI/HmGui/`, иерархия **Page → View → Component** (`UICore/`):
- Компоненты имеют `id`, типизированные объявления и **редактируемое в runtime
  состояние** (`ComponentState`, `ComponentTree`, `Look` — стили отдельно от
  layout). Ближайший аналог `oncraft.ui-document` v1.
- **HUD — отдельный фреймворк** (`Components/Hud/`): режимы
  (`HudModeIcons/Rules/Switcher`), профили, пресеты и **моддинг через песочницу**
  (`HudMods`, `HudModHost`, `HudModSandbox`, `HudModKit`).
- Связка ввод↔UI: `ControlsHelp.keysOf(ShipActions.Mine)` — из привязок
  генерируются подсказки клавиш на HUD. **Привязки = единственный источник
  истины и для ввода, и для UI-подсказок.**

### Ввод: декларативные ActionBindings
- `InputContext`: `Flight`, `UI`, `Application`; `InputManager` — реестры
  контекстных групп.
- Типы `Control`: `Single`, `Combo` (аккорды), `Pair`, `GamepadAxis` с кривой
  отклика **`mult`/`bias`/`expn`**.
- `ActionBinding.lua`: deadzone аналога (0.001), порог удержания (0.3 c),
  **выбор доминирующего устройства**, одноразовое потребление (`consume*`),
  трекер удержания.
- Контекстозависимость: колесо мыши = зум камеры, в полёте = газ; ПКМ
  освобождает курсор (`PlayerController` с `inputBlocked`/`cursorFree`).
- `GamepadCursorActions` — полный геймпад-навигатор UI (два стика = курсор,
  триггеры = boost, A/B = confirm/cancel).
- События — именованные **EventTunnels** с weak-ref трекером владельцев.
- Игрок разбит на доменные менеджеры (`PlayerAim`, `PlayerArmament`,
  `PlayerMining`, `PlayerTrade`, ...) + ECS-компоненты/системы.

### Выводы для OnCraft
1. Кривые ответа аналоговых осей (`mult/bias/expn` + deadzone) — в
   `:input-actions` есть deadzones/buffering, но нет response curves.
2. Привязки как источник истины для HUD-подсказок — input-map JSON может
   генерировать in-game подсказки.
3. Холд-трекинг (0.3 c) — для зарядного оружия/варпа.
4. «Освобождение курсора» (ПКМ) как first-class состояние ввода.

---

## 2. Endless Sky (детально, clean-room)

**Архитектура:** C++ с собственным UI-фреймворком, SDL2/SDL3. GPL-3.0+ —
не для заимствования, только как референс идей.

### UI: два стека панелей + отложенные операции
- `UI` — стек `Panel`, dispatch событий **сверху вниз в обратном Z-порядке**,
  отложенные push/pop (очередь обрабатывается позже — как deferred commands
  в ECS OnCraft).
- `main.cpp`: **два независимых стека** — `menuPanels` (модальные) и
  `gamePanels` (HUD); активный: `menuPanels.IsEmpty() ? gamePanels : menuPanels`.
- `ClickZone<Type>` — шаблонная зона клика с типизированным payload
  (замыкание / горячая клавиша / команда / идентификатор действия).
- `Screen` + RAII-guard `ScreenDimensionsGuard` для временной смены размеров.
- `MainPanel.h`: Engine не знает ни о панелях, ни о клавишах — симуляция
  отделена от презентации.

### Ввод: Command как per-tick намерение + постоянные приказы
- `Command` — **64-битная маска флагов + дробный параметр** (поворот — float):
  одно событие за тик несёт движение + стрельбу + взаимодействие.
  Переназначения в preferences с **детектором конфликтов**.
- `Orders`/`OrderSet` — **постоянный битсет приказов кораблю**, живёт между
  тиками, отдельно от сиюминутных команд.
- `Ship::SetCommands(Command)` на каждый шаг; `SetCommands(FireCommand)` с
  `UpdateWith` (накопление огненного намерения).
- **AI использует тот же интерфейс Command** (`FORWARD|BACK|LEFT|RIGHT|
  AUTOSTEER|STOP`) — единая абстракция управления для игрока и ИИ.
- Мелочи: синхронизация ускорения времени с CapsLock
  (`FastForwardCapsLockSync`), таймаут скрытия курсора,
  `PlayerInfo::HandleEvent` (события корабля `CAPTURE` и т.п. с ссылкой на UI).

### Выводы для OnCraft
5. Разделение «приказы» (постоянное намерение) vs «команды» (per-tick) —
   для autopilot/fleet AI уместен отдельный слой постоянных приказов.
6. Единый Command-интерфейс для игрока и AI — экономит код.
7. Двухстековый UI (модальный vs HUD) с отложенным push/pop подтверждает
   правильность ui-document/deferred-подхода.

---

## 3. Destination Sol (лёгкий проход)

**Стек:** Java/libGDX (Terasology Foundation), Apache-2.0.

- `input/DefaultControls.java` — enum, реализующий `InputControls`:
  `(controlName, displayName, EnumSet<ControlType>, defaultInputs)`;
  `ControlType` ∈ KEYBOARD/MIXED/...; **модули создают собственные
  enum-реестры** (javadoc). Переназначение через `GameOptions.getControl()`.
- `SolInputManager` — стек экранов с **отложенным add/remove**
  (`screensToAdd`/`screenToRemove`), мульти-тач `InputPointer[4]`,
  таймаут показа курсора, NUIManager.
- UI: `SolUiScreen`/`SolUiBaseScreen`, `SolUiControl`, `SolLayouts`,
  `UiDrawer`, `DisplayDimensions`, `FontSize`.

**Вывод:** `:input-actions` (versioned JSON, runtime remapping, profiles,
buffering, chords) строже. Полезна идея: **модули декларируют свои контроли
в своём контенте** (как modules в DS), а не правкой общего файла.

---

## 4. Ore Infinium (лёгкий проход)

**Стек:** Kotlin/libGDX/Artemis ECS, MIT. Воксельная песочница.

- `InputSystem.kt` — опрос `leftMouseDown/rightMouseDown` прямо в
  `processSystem()`; комментарий о разделение «polling vs event».
- GUI — libGDX scene2d. Поучительна только организация
  `systems/client` + `systems/server` с protobuf (аналог у OnCraft уже есть).

**Вывод:** низкая ценность; подтверждает разделение client/server systems.

---

## 5. Elodin (лёгкий проход)

**Стек:** Rust/Bevy ECS, фреймворк полётного ПО дронов, Apache-2.0.
Не игра. Но `libs/elodin-editor` — **референс egui-архитектуры**:
- Bevy + egui 0.34, модульная UI-композиция: `command_palette`, `gauges`,
  `inspector`, `plot`/`plot_3d`, `schematic`, `timeline`,
  **`tiles` (egui_tiles — dockable layout)**, `window`, `hierarchy`,
  `log_stream`.
- `elodin-witness` — детерминированная запись/воспроизведение (близко к
  replay-autosave OnCraft).
- `apps/elodin-web` — web-приложение.

**Вывод:** для роста `-DebugUi` egui-инспектора native-клиента смотреть
`libs/elodin-editor/src/ui/`; witness — референс детерминизма.

---

## 6. Monohud (лёгкий проход, прямой кандидат для ui-web)

**Стек:** TypeScript/React, MIT — можно заимствовать код с атрибуцией.

- Monorepo: `tokens` → `css` → `fx` → `hologram` → `react`.
- `MonohudProvider`: `motion` (уровни анимации), `theme`
  (monochrome/sodium/ion/ember), **`alert` = none/caution/red** (окраска
  рамок/краёв по состоянию корабля), **`distortion` 0–1 — «сбои сигнала»,
  задаётся из состояния игры**: `distortion={1 - hull}`.
- `packages/fx` — **процедурная генерация sci-fi рамок**:
  `framePath/frameDetail/frameAccents(size, {cut, notch})` рисуют SVG-арт
  (внутренние линии, тики, штриховка, метки) по размеру и спеку срезов углов.
- Cockpit, Starfield (`warp`), Toast, overlays — на Base UI
  (доступность/клавиатура из коробки).

**Вывод:** кандидат для `ui-web/`: design tokens, provider с
game-state-driven параметрами, процедурные рамки — как основа или источник
идей для B8-эталонных HUD-элементов (сначала автономный HTML-макет, по
правилу AGENTS.md).

---

## Применимость к OnCraft (консенсус)

**Прямо применимо (чистые лицензии):**
- Response curves аналоговых осей в `:input-actions` (LTR).
- HUD-подсказки из input-map JSON (LTR `ControlsHelp`).
- Модульные контроли в контенте модулей (DS).
- Monohud: tokens/provider/рамки для `ui-web/` (MIT, можно код).
- egui-референсы для native-клиента (Elodin).

**Clean-room только (GPL):**
- Приказы vs команды, единый Command для игрока и AI (Endless Sky).
- Модальность двух UI-стеков, отложенный push/pop (подтверждение паттерна).

## Продолжение исследования (этап 2)

### 7. Space Station 14 + RobustToolbox (MIT, C#) — детально

**Репозитории:** `space-wizards/space-station-14` (3929★, активен, MIT) и
движок `space-wizards/RobustToolbox` (719★). **Лицензионная оговорка**
(`legal.md`): код, внесённый **до 13.03.2019 12:00 UTC — GPLv3**; после —
**MIT**; ассеты (изображения/модели) — CC BY-SA 3.0. Для OnCraft: поздний код
RobustToolbox и SS14 — commercially friendly; ранний движковый код — чистый
clean-room.

**Ввод (`Robust.Shared/Input` + `Robust.Client/Input`):**
- `BoundKeyFunction` — именованные строковые действия (`"MoveUp"`,
  `"UseItemInHand"`), сгруппированные в доменные static-классы
  (`EngineKeyFunctions`, `ContentKeyFunctions` в SS14) с атрибутом
  `[KeyFunctions]`. Богатый каталог: `FocusChat`, `OpenInventoryMenu`,
  `SmartEquipBackpack`, `CycleChatChannelForward`...
- `KeyFunctionId` — упакованный struct-ID для сетевых сообщений
  (экономия трафика вместо строк).
- `InputCmdMessage` — **сетевая команда ввода**: `Tick`, `SubTick`,
  `InputFunctionId`, `InputSequence` (порядковый номер);
  `IComparable` по sequence — порядок/дедупликация из коробки.
- `InputCmdHandler` — обработчик с `Enabled`/`Disabled`-делегатами
  (Down/Up), флагом `FireOutsidePrediction`;
  `PointerInputCmdHandler` — с `EntityCoordinates` + `EntityUid`
  (клики по сущностям мира).
- `InputContextContainer` — **иерархические именованные контексты** с
  родительскими связями (`New(uniqueName, parentName)`), активный
  контекст, **отложенное переключение** (`DeferringEnabled` — чтобы
  переключение контекста не порождало реентрантные события ввода),
  событие `ContextChanged`.
- `CommandBinds` — неизменяемый набор привязок (builder),
  **регистрация/анрегистрация по типу-владельцу**
  (`Unregister<TOwner>()`) — модульная модель: система регистрирует
  свои bind'ы и может снять их целиком.
- Привязки пользователя персистятся в **`/keybinds.yml`** (YAML) —
  runtime-remeapping с записью в конфиг.
- `ClientGameStateManager`: очередь `_pendingInputs`; при prediction
  пропускаются команды с `InputSequence <= _lastProcessedInput`
  (дедупликация); цель prediction =
  `LastProcessedTick + TargetBufferSize + lagTickCount + PredictTickBias`.
- UI-фокус: `CheckUIIsFocused`, `UIKeyBindStateChanged` — когда UI в
  фокусе, он **потребляет** клавиши до игрового ввода.

**UI (`Robust.Client/UserInterface`):**
- `Control` — базовый контрол с partial-классами (Input, Properties,
  Animation, Style, Layout); события `MouseEntered/Exited`,
  `KeyBindDown/Up`, `MouseWheel`, `MouseMove`.
- Большая библиотека `Controls/` (Button, CheckBox, ItemList, LineEdit,
  ScrollBar, OptionButton, Popup, MenuBar, RichTextLabel, GridContainer,
  ScrollContainer...).
- **XAML-стилизация**: `Robust.Xaml` — XamlX-компилятор, который
  компилирует XAML в IL (`RobustXamlILCompiler`), Proxy/Binding/
  NameScope — полноценный XAML→IL пайплайн для стилей и тем
  (`UiTheme`, `DefaultStylesheet`, `Stylesheets/`, `Themes/`).
- `States`/`Screens` — управление экранами через game-state manager.

**Применимость к OnCraft:**
1. `InputCmdMessage` (Tick/SubTick/Sequence + дедупликация по sequence)
   ≈ наш `CommandGate` с `commandId` — подтверждение подхода; можно
   добавить `SubTick`-精细ность и упорядочивание по sequence.
2. Иерархические контексты с deferred-переключением — расширение
   `:input-actions` (контекст-дерево вместо плоских имён).
3. Регистрация bind'ов по владельцу (`Unregister<TOwner>`) — модульная
   модель привязок: контент-модули регистрируют и снимают свои actions.
4. `keybinds.yml` ≈ наш `input-map.json` + user profiles — подтверждение.
5. XAML→IL стилизация — референс для тем/стилей `oncraft.ui-document`
   (декларативные стили вместо хардкода).

### 8. thetawave (MIT, Rust + Bevy 0.14)

Физический space-shooter; WASM-поддержка (`include_bytes!` для конфига
на wasm32, `wasm-page-template`).

- **Ввод через leafwing-input-manager**: `config/input.ron` (RON-конфиг)
  → `InputMap` на класс устройства (`menu_keyboard`, `menu_gamepad`,
  `player_keyboard`, `player_mouse`, `player_gamepad`); на сущности
  игрока — `InputManagerBundle<Action> { action_state, input_map }`.
- Разделение «menu actions» и «player actions» — два разных
  `InputManagerBundle`-компонента.
- UI — Bevy-плагины по игровым состояниям (`UiPlugin`,
  `GameUiPlugin`, `MainMenuUIPlugin`, `PauseMenu`, `Victory`,
  `CharacterSelection`); события `ButtonActionEvent` для кнопок.

**Применимость:** подтверждает паттерн «конфиг привязок (RON/JSON) →
InputMap per device class → ActionState per entity» — у OnCraft
`input-map.json` + `:input-actions` уже есть аналог; идея раздельных
map'ов для menu vs gameplay уместна.

### 9. leafwing-input-manager (Apache-2.0, Rust, активен 2026-11)

Библиотека ввода для Bevy — **ближайший аналог `:input-actions`**:
- Many-to-many mapping action↔input; `InputMap` per entity,
  `ActionState` per entity (единая точка чтения состояния ввода).
- Dual-axis аналог: **deadzone, sensitivity, clamping**;
  виртуальный D-pad из произвольных кнопок.
- **Chords** (`ButtonlikeChord`) — аккорды из произвольных кнопок.
- UI-кнопки → действия: один компонент связывает клик кнопки с
  action'ом на сущности.
- `clashing_inputs.rs` — **детектор конфликтующих привязок**.
- `input_processing/` — обработка аналоговых осей.

**Применимость:** сверить с `:input-actions`: (а) API для response
curves (sensitivity/clamping vs наши mult/bias/expn из LTR), (б)
детектор конфликтов привязок (у OnCraft, похоже, есть remapping, но
конфликты не проверяются), (в) виртуальный D-pad.

### 10. FlightGear (GPL-2.0+, C++/SimGear) — clean-room референс для `:input-actions`

**Архитектура ввода (`src/Input/`):**
- `FGInput` — подсистема-группа: единая обработка источников (клавиатура,
  джойстик, мышь, panel switches) и **runtime-переопределение любого
  action**.
- `FGDeviceConfigurationMap` — **XML-конфигурация устройств**: сканирование
  каталога, per-device-name конфиги, кэш чтения по файлам
  (`readCachedData`/`refreshCacheForFile`), суффиксы для переопределения.
- `FGCommonInput::read_bindings` — чтение узлов `binding` из property-tree
  (SGPropertyNode) с **модификаторами** (`mod-xxx`) и именем модуля;
  платформенные суффиксы (windows/mac/unix).
- `SGBinding`/`SGBindingList` (SimGear) — стандартная абстракция привязки.
- Отдельная утилита `fgjs` — конфигуратор джойстика, пишущий XML.

**Применимость (clean-room, GPL не копировать):**
1. Per-device XML-конфиги с кэшем — аналог `input-map.json` + user
   profiles; идея «конфиг на устройство отдельно от action-каталога».
2. Модификаторы (`mod-ctrl` и т.п.) и платформенные суффиксы привязок.
3. Runtime-ребиндинг как first-class цель подсистемы.

## Продолжение исследования (этап 3) — разные жанры

### 11. OpenRA (RTS, GPL-3.0, C#) — clean-room референс

**Ввод и хоткеи (`OpenRA.Game/Input/`, `OpenRA.Mods.Common/`):**
- `Hotkey` — `readonly struct` из `Keycode + Modifiers`; `TryParse` из
  строки (`"Shift+Ctrl"`-формат через split по пробелу), `FromKeyInput`
  из `KeyInput`; `HotkeyReference` — для конфигурации. Чистый парсинг
  без регистрозависимости enum'ов.
- `DefaultInputHandler` — тонкий делегат в widget-систему
  (`Ui.HandleKeyPress/HandleTextInput/HandleInput`), всё через
  `Sync.RunUnsynced` — **ввод фокус-зависимый**: события идут через
  дерево виджетов, а не в game-логику напрямую.
- `ControlGroups` (trait мира) — классические RTS control groups:
  `List<Actor>[]`, операции `SelectControlGroup` /
  `CreateControlGroup` / `AddSelectionToControlGroup` /
  `CombineSelectionWithControlGroup`; группы настраиваются через
  `TraitInfo.Groups` (`["1".."9","0"]`); `IGameSaveTraitData` —
  сохранение в сейв.
- Selection-визуал отделён от логики: `SelectionBoxAnnotationRenderable`,
  `SelectionBarsAnnotationRenderable` — аннотации рендера (isometric +
  sprites), а не прямой рендер из тrait'ов.
- Хоткеи как widget-логика: `Widgets/Logic/Ingame/Hotkeys/`
  (`RemoveFromControlGroupHotkeyLogic` и т.д.).

**Применимость (clean-room):**
1. `Hotkey` = `Keycode + Modifiers` со строковым парсингом — компактный
   формат для `input-map.json`/user profiles.
2. Control groups + `Combine`-семантика — если в OnCraft появится
   RTS-подобный слой (флоты, группы кораблей).
3. Фокус-зависимый ввод через дерево виджетов — подтверждение
   паттерна «UI в фокусе потребляет клавиши» (SS14).

### 12. Daemon (FPS, **BSD-3-Clause** ✅, Quake-3 lineage) — можно код

**Лицензия:** `LICENSE.txt` — BSD-3-Clause (заголовки GPL в файлах —
наследие id Software/Quake-3, но итог — BSD). Активен (push 2026-12).

**Ввод (`src/engine/client/cl_input.cpp`, `key_binding.cpp`, `keys.h`):**
- **`CL_KeyMove(usercmd_t *cmd)`** — «sets the usercmd_t based on key
  states»: состояние кнопок → **команда движения** → отправляется на
  сервер. Тот же паттерн «input → команда → CommandGate» у OnCraft
  (`SET_VEHICLE_INPUT`).
- **`CL_KeyState(&kb[KB_RIGHT])`** — нормализованное состояние клавиши
  (0..255) — **analog ramp для удержания**: клавиатура как аналоговый
  источник (постепенное ускорение при зажатии).
- **`+cmd`/`-cmd` привязки** (`builtinButtonCommands`) — press/release
  семантика прямо из биндингов (`-attack` → release).
- Cvar-тюнинг: `cl_mouseAccel` + `cl_mouseAccelStyle` (0: 'legacy'
  квадратичная, 1: 'new' экспоненциальная) + `cl_mouseAccelOffset`,
  `sensitivity` — **разделение кривой mouse acceleration на风格**.
- `cl_consoleKeys` cvar с префиксом `hw:` (hardware key) — настройка
  клавиш консоли.
- `key_identification.cpp` / `keycodes.h` — слой идентификации клавиш
  (раскладки/скан-коды).

**Применимость:** BSD-3 — **можно заимствовать код с атрибуцией**:
1. Analog key ramp (`CL_KeyState`) — плавное ускорение с клавиатуры
   (для корабельного полёта уместно).
2. Разделение кривых mouse accel (quadratic vs exponential) — как
   настройка response curves в `:input-actions`.
3. `+cmd`/`-cmd` — press/release-семантика actions.

### 13. SuperTuxKart (гонки, GPL-3.0+, C++/Irrlicht) — clean-room

**Ввод (`src/input/`):**
- `Input` struct — привязка: `InputType` (`IT_KEYBOARD`,
  `IT_STICKMOTION`, `IT_STICKBUTTON`, `IT_MOUSEMOTION`,
  `IT_MOUSEBUTTON`) + `device_id` + button/axis id +
  `AxisDirection` (`AD_NEGATIVE/POSITIVE/NEUTRAL`) + **`AxisRange`
  (`AR_HALF/AR_FULL`)** — полуось для чувствительности руля!
- `PlayerAction` enum — каталог действий: `PA_STEER_LEFT/RIGHT`,
  `PA_ACCEL`, `PA_BRAKE`, `PA_NITRO`, `PA_DRIFT`, `PA_RESCUE`,
  `PA_FIRE`, `PA_LOOK_BACK`, `PA_PAUSE_RACE`, `PA_MENU_*`.
- `InputManager`: **`InputDriverMode`** (`MENU`, `INGAME`,
  `INPUT_SENSE_KEYBOARD`, `INPUT_SENSE_GAMEPAD`, `BOOTSTRAP`) — режимы
  драйвера ввода; per-gamepad held-состояние с таймерами (задержка
  перед новым axis move в меню — анти-дребезг).
- Per-device конфиги: `device_manager`, `gamepad_config`,
  `keyboard_config`; `binding.cpp` — XML-сериализация.

**Применимость (clean-room):**
1. `AxisRange HALF/FULL` — готовый механизм «половина оси» для
   чувствительности (steering vs nitro).
2. `InputDriverMode` — контексты ввода (menu/ingame) + input sense
   (клавиатура vs геймпад) как одно поле.
3. Анти-дребезг геймпад-осей в меню через таймеры.

### 14. Hypersomnia (top-down shooter, AGPL-3.0, свой движок) — clean-room

**Ввод (`src/application/input/`, `src/game/`):**
- `input_settings` — **per-character настройки ввода**:
  `per_character_input_settings { crosshair_sensitivity: vec2,
  forward_moves_towards_crosshair, pickup_swaps_wielded_firearm }` —
  у каждого персонажа свои настройки прицела/перемещения.
- `swap_mouse_buttons_in_akimbo` — смена кнопок при дуальной стрельбе.
- **`auto_zoom_out_near_screen_edges`** — авто-отдаление камеры у края
  экрана (camera edge assist) — важно для top-down/isometric.
- Архитектура **«input pass»** (`input_pass_result.h`) — staged
  обработка ввода (проходы: intent → motion → gameplay).
- `augs/misc/basic_input_intent.h` / `basic_input_motion.h` —
  абстракции intent/motion.
- `GEN INTROSPECTOR` макрос — код-генерация сериализации настроек.

**Применимость (clean-room):**
1. Per-entity (per-character) настройки ввода — если у OnCraft будет
   несколько управляемых сущностей (лоцман, пилот, инженер).
2. Camera edge assist — для izomетрического/топ-даун вида в
   render-client-rs.
3. Staged input passes — чёткая разделённость «ввод → намерение →
   движение» в `:input-actions`.

### 15. Egregoria (city builder, GPL-3.0, Rust/winit+egui) — clean-room

**Ввод (`native_app/src/inputmap.rs`, `engine/src/input.rs`):**
- **`InputTree` — префиксное дерево (trie) для матчинга аккордов**:
  узлы `FastMap<UnitInput, Box<InputTree>>`, где `UnitInput` =
  `Key | KeyScan(u32) | Mouse | WheelUp | WheelDown`. Один проход
  `query(pressed_keys, pressed_scancodes, pressed_mouse, wheel_delta)`
  → все подходящие комбинации.
- **`just_act` vs `act`**: `act` = нажатые сейчас (из trie),
  `just_act` = diff с прошлым кадром — **edge-детекция нажатия**.
- **`InputCombination::is_valid()`** — валидация привязок: модификаторы
  + **ровно один** primary (ключ/мышь/колёсо);
  `is_modifiers_only()` — отдельный случай.
- `Bindings` = `BTreeMap<InputAction, InputCombinations>` с serde —
  **runtime-ребиндинг из конфига**; `DEFAULT_BINDINGS` —
  сериализуемая таблица по умолчанию.
- **Двойной маппинг**: `KeyScan` (physical, layout-independent) +
  `Key` (logical) — привязки работают на любой раскладке.
- `InputContext.end_frame()` — очистка per-frame состояния (last
  characters, wheel delta, screen delta).

**Применимость (clean-room) — самый прямой кандидат для `:input-actions`:**
1. **Trie для аккордов** — O(n) матчинг вместо перебора комбинаций;
   прямо применим к chords/модификаторам.
2. **Валидация комбинаций** (`is_valid`: ровно один primary) — отлов
   некорректных привязок при загрузке конфига.
3. **Physical + logical двойной маппинг** — привязки по скан-кодам
   (раскладка-независимые) + логические ключи; у OnCraft в
   `input-map.json`, похоже, только один из двух.
4. `just_act`/`act` diff — стандартный паттерн press-edge.

## Продолжение исследования (этап 4)

### 16. ETEngine (space sim движок, **MIT** ✅, C++14) — можно код

**Репозиторий:** `Illation/ETEngine` (819★, C++14, активен 2026-01).
**Лицензия:** MIT (`LICENSE.md`, © Leah Lindner 2020) — commercially friendly.

**Ввод (`Engine/source/EtCore/Input/`):**
- **`I_RawInputListener` — приоритетная цепочка слушателей**: метод
  `GetPriority()` («listeners with higher priority get to process and
  consume input first»); обработчики возвращают `true` = событие
  **consumed**. Разделение raw-провайдера (платформенный) и менеджера.
- `InputManager` — синглтон, реализует слушателя; poll-состояние:
  `GetKeyState`/`GetMouseButton`/`GetMousePos`/`GetMouseMove`/
  `GetMouseWheelDelta`; `m_IsRunning` для quit.
- `RawInputProvider`/`RawInputListener` — инъекция ввода из любой
  библиотеки (рендер-后端 не знает о вводе).

**UI (`Engine/source/EtGUI/`):**
- **RML-документный GUI**: `GuiDocument` (текст RML-разметки),
  `GuiDocumentAsset` — **UI-определение как загружаемый ассет
  (`LoadFromMemory`)**, `DataModel`/`DataModelFactory`, `RmlDebug`
  (отладчик RML), интеграция ImGui.
- `EtEditor`: `SceneEditor` + `SceneEditorListener`
  (`OnShown`/`OnSceneSet`/`OnEditorTick`) + `SceneSelection` —
  редактор сцен с listener-моделью.

**Применимость:**
1. MIT — можно заимствовать код/архитектуру напрямую.
2. **RML-документ как ассет** — прямой аналог концепции
   `oncraft.ui-document` v1 (версионированный документ UI → рантайм);
   сверить формат/жизненный цикл.
3. Приоритетная цепочка слушателей с consume-семантикой — модель для
   диспетчеризации ввода в `:input-actions`.

### 17. Warzone 2100 (sci-fi RTS, GPL-3.0+, C++) — clean-room, богатая модель

**Репозиторий:** `Warzone2100/warzone2100` (4093★, активен — push
2026-12-12). **Лицензия:** GPL-3.0 (`COPYING`) — clean-room.

**Ввод (`src/input/` — самая зрелая из изученных моделей):**
- **Версионированный `keymap.json`**: `KEYMAP_FORMAT_VERSION = 3`
  («Version 3 added the gamepad slot»); `setKeyMapJsonPath`,
  `load`/`save`.
- **Контексты с двумя приоритетами**: `ContextPriority { prioritized,
  active }`; состояние `PRIORITIZED` / `ACTIVE` / `INACTIVE`; именованные
  контексты: `ALWAYS_ACTIVE`, `BACKGROUND` (низкий приоритет, не
  исполняется если что-то другое привязано), `GAMEPLAY`, `RADAR`
  (пока курсор над радаром), `RESEARCH_TREE`, `CONSOLE`, debug-контексты.
- `PriorityCondition` — **предикат-условие приоритизации**
  (`std::function<bool()>`); `updatePriorityStatus()`.
- **Стек состояний контекстов**: `ContextManager::pushState()` /
  `popState()` — снапшот всех состояний контекстов на стек;
  `makeAllInactive()` (напр. на экране дизайна); `registerContext()`.
- **Конфликты**: `KeyMappings::findConflicting(meta, input, contextId,
  contexts)` — детекция; `removeConflicting(...)` — **авто-устранение**
  (при переназначении клавиши conflicting-бинды удаляются).
- **`KeyCombination` = `KeyMappingMeta` + `KeyMappingInput` +
  `KeyAction`** (`DOWN`/`PRESSED`/`RELEASED`) — полная структура
  комбинации: модификаторы + ввод + фаза.
- **Слоты**: `KeyMappingSlot { PRIMARY, SECONDARY, GAMEPAD }` —
  несколько привязок одного действия на разные устройства/роли.
- **Типы привязок**: `KeyMappingType { ASSIGNABLE, FIXED, HIDDEN }` —
  свободно переназначается / виден но неизменяем / скрыт из опций.
- `KeyMappingInputSource { KEY_CODE, MOUSE_KEY_CODE, GAMEPAD }` —
  типизированный union + хэш со смещениями (без коллизий источников).
- `InputManager`: `resetMappings(bForceDefaults, cfg)` /
  `saveMappings()` / `processMappings(bAllowMouseWheelEvents)` /
  **`findCurrentMapping(...)` — поиск текущей привязки для HUD-подсказок**;
  per-player `DebugInputManager`; `markerKeyFunctions` (клавиши маркеров
  карты); `addDefaultMapping(keys, info, slot)`.
- Отдельно: `gamepadcursor` (курсор для геймпада в RTS-навигации),
  `touchbindings`/`touchfeedback`, `debugmappings`.

**Применимость (clean-room) — эталон для `:input-actions`:**
1. Версионированный keymap JSON ≈ наш `input-map.json` — подтвердить
   схему и версионирование.
2. Контексты с двумя приоритетами + предикат + **стек push/pop** —
   модель для deferred-контекстов (сравнить с RobustToolbox-иерархией).
3. `findConflicting`/`removeConflicting` — **детекция + авто-устранение
   конфликтов при ребиндинге** (у leafwing только детекция).
4. Слоты PRIMARY/SECONDARY/GAMEPAD + типы ASSIGNABLE/FIXED/HIDDEN —
   для player profiles и «нельзя переназначить» действий.
5. `findCurrentMapping` для HUD-подсказок — связка с LTR `ControlsHelp`.

### 18. Bevy `bevy_input` (Apache-2.0/MIT, 50413★, активен)

**Крейт `crates/bevy_input`** (sparse-клон): `axis.rs`,
`button_input.rs`, `gamepad.rs`, `gestures.rs`, `keyboard.rs`,
`mouse.rs`, `touch.rs`, `common_conditions.rs`.

- **`ButtonInput<T>`** — ресурс состояния: `pressed` / `just_pressed` /
  `just_released`; **`clear_just_pressed`/`clear_just_released`** для
  случая «несколько систем проверяют, но одна должна отреагировать»;
  таблица сложности операций; **window-focus семантика**:
  `ButtonInput<KeyCode>` привязан к фокусу окна (потеря фокуса →
  `just_released`), геймпад независим.
- **Двойной маппинг**: `ButtonInput<Key>` (logical, раскладка) +
  `ButtonInput<KeyCode>` (physical) — подтверждение паттерна Egregoria.
- **События vs состояние**: сообщения `KeyboardInput`/`MouseButtonInput`/
  `MouseMotion`/`MouseWheel` отдельно от ресурсов;
  `AccumulatedMouseMotion`/`AccumulatedMouseScroll` — аккумуляция.
- **Геймпад**: события `GamepadAxisChangedEvent`/
  `GamepadButtonChangedEvent`/`GamepadButtonStateChangedEvent` +
  `Raw*`-варианты; `GamepadSettings`; **`GamepadRumbleRequest`** —
  вибро-запросы как события.
- **Gestures** (feature): `PinchGesture(f32)`, `RotationGesture(f32)`,
  `DoubleTap` — платформенные (macOS/iOS), как сообщения.
- `#![forbid(unsafe_code)]`, `no_std`-совместим; `Axis<T>` — дженерик
  оси; `InputSystems` — `SystemSet` для порядка обновления.

**Применимость (Apache-2.0/MIT — можно код/архитектуру):**
1. `clear_just_pressed` — явный API для «одна система реагирует»
   (проблема, которую решает Egregoria-диффом).
2. Focus-семантика: клавиатура при потере фокуса релизится —
   поведение для Compose/LWJGL-клиента.
3. Разделение raw-событий и накопленного состояния; rumble как событие.
4. Для `render-client-rs` (wgpu): Bevy — референс ECS-ввода
   (сравнить с leafwing).

### 19. dxx-rebirth (Descent-ремейк, GPLv3 + Parallax exception)

**Репозиторий:** `dxx-rebirth/dxx-rebirth` (650★, C++, push 2026-11).

**Разбор лицензии (`COPYING.txt`):**
- Оригинал Descent — **проприетарная лицензия Parallax** (рестриктивна);
- вклад DXX/Rebirth — **GPLv3**;
- **special exception** («Additional permission» по §7 GPLv3): требования
  GPLv3, конфликтующие с лицензией Parallax, **не применяются** в extent,
  необходимом для предотвращения конфликта; остальное — строго GPLv3.
- **Вывод:** фактически GPLv3; **clean-room only**; код оригинального
  Descent использовать нельзя вообще.

**Ценность для OnCraft: низкая** — legacy 3D-space-sim ремейк; ввод
(flight controls) не богаче изученных; лицензия ограничивает. Исключение
из исследования.

### Не клонировались (остаточные кандидаты)

| Репозиторий | Лицензия | Что интересного |
|---|---|---|
| `griefly/griefly` | MIT | space-station ремейк, dormant с 2019 |
| `TheOpenSpaceProgram/new-ospgl` | MIT | небольшая space exploration игра на OpenGL |
| `npruehs/ue4-rts` | MIT, 766★ | RTS-плагин для Unreal 4 (плагинный подход) |
| `MegaGlest/megaglest-source` | не определена | RTS-движок; требует разбора лицензии |
| `OpenSAGE/OpenSAGE` | GPL-3.0 | SAGE-ремейк; чистый clean-room |

## Итоговые приоритеты для OnCraft (обновлено, этап 4)

### `:input-actions` — сводка лучших находок по подсистемам

| Подсистема | Лучший источник | Суть |
|---|---|---|
| Матчинг аккордов | Egregoria §15 | trie за O(n) + валидация «ровно один primary» |
| Контексты | Warzone §17 + RobustToolbox §7 | два приоритета + предикат + стек push/pop; deferred-переключение |
| Конфликты | **Warzone §17** | `findConflicting` + `removeConflicting` (авто-устранение при ребиндинге) |
| Формат keymap | **Warzone §17** | версионированный JSON v3 + слоты PRIMARY/SECONDARY/GAMEPAD + ASSIGNABLE/FIXED/HIDDEN |
| Response curves | LTR §1 + Daemon §12 (BSD) | mult/bias/expn + разделение кривых accel |
| Двойной маппинг | Egregoria §15 + Bevy §18 | physical (скан) + logical (раскладка) |
| Press-edge | Bevy §18 (`clear_just_pressed`) + Egregoria (diff) | явный API для «одна система реагирует» |
| Осевая чувствительность | STK §13 (`AxisRange HALF/FULL`) + leafwing (deadzone/sensitivity) | |
| Диспетчеризация | ETEngine §16 (приоритетная цепочка + consume) | |
| HUD-подсказки | Warzone §17 (`findCurrentMapping`) + LTR `ControlsHelp` | |
| Focus-семантика | Bevy §18 (keyboard релиз при потере фокуса) | |

### Остальные направления

1. **`CommandGate`/net**: SubTick + sequence (SS14); input→command
   подтверждён (Daemon `CL_KeyMove`, Warzone `processMappings`).
2. **`oncraft.ui-document`**: **RML-документ как ассет (ETEngine §16,
   MIT — можно код)** + XAML→IL стили (RobustToolbox);
   стек состояний контекстов (Warzone).
3. **`ui-web`**: Monohud (MIT — можно код); provider из game-state.
4. **Native egui/wgpu**: Bevy `bevy_input` как ECS-референс для
   render-client-rs; Elodin-editor (dockable tiles).
5. **Исключено**: dxx-rebirth (ограничительная лицензия, низкая ценность).

### Лицензионный итог (что можно брать напрямую)

- **MIT/Apache-2.0/BSD (код с атрибуцией):** Limit Theory Redux, Ore
  Infinium, Monohud, Elodin, leafwing-input-manager, **Daemon**,
  **ETEngine**, **Bevy**.
- **CC0 (ассеты):** Kenney.
- **Clean-room только (GPL/AGPL):** Endless Sky, Space Station 14 /
  RobustToolbox (код до 2019-03-13 — GPLv3; после — MIT), OpenRA,
  SuperTuxKart, Hypersomnia, Egregoria, FlightGear, **Warzone 2100**,
  dxx-rebirth.
- **Нельзя использовать:** оригинальный Descent (Parallax), Homeworld.

### UI-продолжение

См. [GITHUB-RESEARCH-GAME-UI.md](GITHUB-RESEARCH-GAME-UI.md) — отдельный срез по UI разных
жанров: 30+ игр и 25+ библиотек, лицензии и top-5 permissive-референсов для `ui-document` v3.