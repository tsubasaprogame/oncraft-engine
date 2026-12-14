# GITHUB-RESEARCH-GAME-UI: открытые UI-стеки игр разных жанров

Дата среза: **2026-12-14**. Звёзды, лицензии и последняя активность взяты из GitHub API на эту
дату. Документ дополняет [GITHUB-RESEARCH-UI-INPUT.md](GITHUB-RESEARCH-UI-INPUT.md): там
управление и 19 sci-fi/жанровых проектов, здесь — именно интерфейсы, разные жанры и библиотеки,
пригодные для OnCraft.

## Обозначения

- ✅ **permissive** (MIT, Apache-2.0, BSD, Zlib, public domain): код можно брать с сохранением
  copyright/NOTICE.
- ⚠️ **copyleft** (GPL, LGPL, MPL, CC-BY-SA): только clean-room — идеи, UX и архитектура; код не
  копировать и не линковать.
- ❌ **проприетарная/двойная**: нужно юридическое решение, по умолчанию не встраивать.
- ★ — звёзды GitHub на дату среза.

## Главное

Лучшие **permissive**-референсы именно для игрового UI:

1. **RobustToolbox / Space Station 14** (MIT после 2019-03-13) — XAML-разметка, style classes,
   stylesheet, layout-контейнеры. Лучший открытый пример архитектуры игрового UI, который можно
   читать и переиспользовать.
2. **Godot `Control`/`Theme`** (MIT) — эталон темизации: Theme, StyleBox, theme overrides,
   контейнеры, focus neighbors.
3. **libGDX `scene2d.ui`** (Apache-2.0) — Table + Skin + Drawable; простой retained UI, родной для
   Kotlin/JVM.
4. **osu!framework** (MIT) — Drawable-дерево, ScreenStack, layout, Bindable; эталон экранного стека
   и жизненного цикла.
5. **RmlUi** (MIT) — HTML/CSS-подмножество для C++/игр; референс, если понадобится CSS-слой.
6. **Ren'Py** (MIT) — screen language + styles; эталон декларативных экранов и диалогов.
7. **egui / Dear ImGui** (MIT/Apache) — только tools/debug; для player-facing HUD лучше retained.

Практический стек для native-рендера OnCraft: **taffy** (MIT, flex/grid layout) + **cosmic-text**
(Apache-2.0, shaping/line breaking). Оба уже используются в Rust-экосистеме (Bevy UI, iced),
лицензии совместимы с Apache-2.0.

## 1. Космос, торговля, 4X

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Endless Sky | 7803 | ⚠️ GPL-3.0 | Собственный OpenGL UI (Panel/Menu), один шрифт, горячие клавиши | Плотные списки, стек панелей, keyboard-first |
| Naev | 949 | ⚠️ GPL-3.0 | Собственный toolkit `tk` | Виджеты и layout без внешней библиотеки |
| Pioneer | 1960 | ⚠️ GPL-2.0+ | Собственный `Gui::` поверх OpenGL | 3D-сцена + 2D-overlay, минимальные панели |
| FreeOrion | 1071 | ⚠️ GPL-2.0 | GiGi (GG), retained widget toolkit | UI вынесен в библиотеку; skin и layout |
| Unciv | 11732 | ⚠️ MPL-2.0 | libGDX scene2d.ui (Table, Skin), Kotlin | Компактный игровой UI на JVM; лучший Kotlin-пример |
| Freeciv | 1644 | ⚠️ GPL-2.0 | GTK/Qt/SDL-фронтенды над одним ядром | Разделение правил и UI; несколько клиентов |

Вывод: в космосе и 4X доминирует собственный retained UI; библиотека FreeOrion (GiGi) — редкий
пример вынесенного игрового тулкита, а Unciv — самый доступный Kotlin-референс.

## 2. RTS и пошаговые стратегии

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| OpenRA | 17972 | ⚠️ GPL-3.0 | Собственные виджеты + YAML chrome-layout на мод | Data-driven HUD, mod-overridable, hotkey hints |
| 0 A.D. | 2829 | ⚠️ GPL-2.0 | GUI XML + JavaScript | Разделение экранов и логики; архивное зеркало, разработка в Gitea Wildfire Games |
| Warzone 2100 | 4093 | ⚠️ GPL-3.0 | Собственные hci-виджеты, часть логики на JS | Плотный command UI, вкладки, очереди |
| Wesnoth | 7035 | ⚠️ GPL-2.0 | GUI2 + WML (`[window]`, `[grid]`) | Окна и темы данными; keyboard-driven |

Вывод: OpenRA — лучший открытый пример «chrome как данные»: раскладка HUD живёт в YAML мода и
переопределяется без пересборки кода. OpenTTD/OpenRCT2 (ниже) дают более низкоуровневый взгляд на
тот же принцип.

## 3. Город, автоматизация, колонии

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| OpenTTD | 8587 | ⚠️ GPL-2.0 | `NWidget` — вложенное дерево виджетов | Ручной layout без CSS; resize и min-size |
| OpenRCT2 | 16684 | ⚠️ GPL-3.0 | Window/Widget + colour themes | Темизация, title sequences, окна |
| Mindustry | 30127 | ⚠️ GPL-3.0 | Arc UI (Table/Element/Styles) | Лёгкий retained UI, очень близок к scene2d |
| Egregoria | 1667 | ⚠️ GPL-3.0 | egui | Immediate mode в симуляции; debug-панели |

Вывод: OpenTTD — эталон предсказуемого ручного layout; OpenRCT2 — эталон сменных палитр;
Mindustry — доказательство, что небольшой собственный retained-тулкит живёт годами.

## 4. RPG, MMO, open world

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| OpenMW | 6836 | ⚠️ GPL-3.0 | MyGUI + XML layouts/skins | Skinning, шрифты, локализация |
| Veloren | 7757 | ⚠️ GPL-3.0 | Форк egui (`voxygen/egui`) | Immediate mode для HUD при дисциплине; кастомные виджеты |
| Space Station 14 | 3929 | ✅ MIT | RobustToolbox: XAML + stylesheets + style classes | Лучший permissive-референс архитектуры |
| RobustToolbox | 719 | ✅ MIT / ⚠️ GPLv3 | UI-движок SS14 | Код до 2019-03-13 — GPLv3, после — MIT; ассеты CC-BY-SA |
| Flare | 1375 | ⚠️ GPL-3.0 | SDL2 + собственные виджеты | Минимализм и масштабирование |
| Cataclysm-DDA | 13655 | ⚠️ CC-BY-SA-3.0 | ncurses + SDL tiles | Максимальная плотность, горячие клавиши; код не permissive |

Вывод: SS14/RobustToolbox — единственный крупный **permissive**-пример полноценного игрового UI с
разметкой и стилями. Veloren показывает, что egui тянет HUD, но ценой ручной стилизации и
тестирования.

## 5. Roguelike

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Dungeon Crawl Stone Soup (`crawl/crawl`) | 3104 | ⚠️ GPL-2.0+ | curses + webtiles | Информационная плотность, keyboard-only |
| Shattered Pixel Dungeon | 6966 | ⚠️ GPL-3.0 | libGDX scene2d.ui | Крупные touch-кнопки, адаптивность |

## 6. FPS и action

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Unvanquished | 1135 | ⚠️ GPL-3.0 | Rocket (libRocket) + CEF | HTML-like HUD в FPS |
| Daemon | 403 | ✅ BSD-3-Clause | Rocket + CEF | Можно читать и переиспользовать код |

Вывод: Rocket/CEF — тяжёлый, но проверенный путь «веб-технологии внутри шутера»; для OnCraft это
аргумент в пользу лёгкого CSS-подмножества, а не полноценного браузера.

## 7. Гонки и авиасимы

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| SuperTuxKart | 5527 | ⚠️ GPL-3.0 | GUIEngine на Irrlicht | Сплит-скрин, HUD, меню |
| FlightGear | 837 | ⚠️ GPL-2.0 | PLIB PUI + Canvas (Nasal/JS) | Приборы как data-driven canvas; GitHub — зеркало, разработка вне GitHub |

## 8. Песочницы

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Luanti (Minetest) | 13972 | ⚠️ LGPL-2.1+ | Irrlicht GUI + formspec | Декларативные формы строками; мод-UI |

Formspec — интересный минимальный DSL: мод описывает форму строкой, движок рисует её сам. Это
ближайший аналог `oncraft.ui-document`, только без версионирования и тем.

## 9. Визуальные новеллы, ритм, JRPG, платформеры, карточные

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Ren'Py | 7150 | ✅ MIT | Screen language + styles + displayables | Декларативные экраны, локализация, диалоги |
| osu! | 19687 | ✅ MIT | osu!framework: Drawable, ScreenStack, Bindable | Экранный стек, layout, жизненный цикл |
| osu!framework | 2054 | ✅ MIT | Drawable-дерево, grid/flow layout | Каркас игрового UI |
| EasyRPG Player | 1283 | ⚠️ GPL-3.0 | Собственный SDL UI по данным RPG Maker | UI из данных проекта |
| SuperTux | 3246 | ⚠️ GPL-3.0 | SDL + собственный UI | Простой платформенный UI |
| Cockatrice | 1850 | ⚠️ GPL-2.0 | Qt Widgets | Карточный стол, lobby, desktop-tool UI |

Вывод: Ren'Py — лучший открытый пример декларативных экранов со стилями; osu!framework — лучший
permissive-пример экранного стека и жизненного цикла игрового UI.

## 10. Движки и тулкиты

| Проект | ★ | Лицензия | UI-стек | Что взять |
|---|---:|---|---|---|
| Godot | 122093 | ✅ MIT | Control/Theme/StyleBox/containers/focus | Эталон темизации и навигации |
| libGDX | 25613 | ✅ Apache-2.0 | scene2d.ui: Table/Skin/Drawable | Эталон простого retained UI |
| KorGE | 3083 | ✅ Apache-2.0/MIT | Kotlin MPP views/scenes | Kotlin-родной UI для игр |
| LittleKt | 399 | ✅ Apache-2.0 | Kotlin scene graph/UI | Лёгкий Kotlin-движок |

## UI-библиотеки

### Immediate mode

| Библиотека | ★ | Лицензия | Применимость |
|---|---:|---|---|
| Dear ImGui | 77471 | ✅ MIT | Debug/tools, редакторы; не player-facing HUD |
| egui | 32821 | ✅ Apache-2.0 | Уже есть в native; debug-панели, инспектор |
| Nuklear | 11564 | ✅ MIT/PD | Минимальный C UI для встраивания |
| raygui | 5325 | ✅ Zlib | Простейший game-UI для raylib-подобных проектов |

### Retained и data-driven

| Библиотека | ★ | Лицензия | Применимость |
|---|---:|---|---|
| LVGL | 25384 | ✅ MIT | Embedded/низкоуровневый retained UI |
| RmlUi | 4731 | ✅ MIT | HTML/CSS-подмножество для игр; лучший CSS-референс |
| MyGUI | 858 | ✅ MIT | XML-layout + skins; опыт OpenMW |
| CEGUI | 585 | ✅ MIT | Классический retained UI; много готовых виджетов |
| libGDX scene2d.ui | 25613 | ✅ Apache-2.0 | Table/Skin; эталон для JVM |
| Myra | 893 | ✅ MIT | UI для MonoGame; компактный retained |
| Gum | 681 | ✅ MIT | Редактор + runtime для игрового UI |
| Jewel | 859 | ✅ Apache-2.0 | IntelliJ-style Compose-компоненты; низкая активность |
| Compose Multiplatform | 19527 | ✅ Apache-2.0 | Основной UI `:ui-desktop` |

### Layout, text, vector

| Библиотека | ★ | Лицензия | Применимость |
|---|---:|---|---|
| Yoga | 18985 | ✅ MIT | Flexbox-layout (C++); проверен React Native |
| taffy | 3873 | ✅ MIT | Rust flex/grid; используется Bevy UI |
| clay | 18545 | ✅ Zlib | Один заголовок, layout + text wrapping; удобен для FFI |
| cosmic-text | 2204 | ✅ Apache-2.0 | Rust shaping, line breaking, fallback-шрифты |
| nanovg | 5757 | ✅ Zlib | Векторная отрисовка UI; лёгкий бэкенд |

`parley` (Apache-2.0/MIT) — альтернатива cosmic-text для сложного текста; в таблицу не включён,
потому что звёзды не снимались в этот срез.

### Web, desktop и Rust app UI

| Библиотека | ★ | Лицензия | Применимость |
|---|---:|---|---|
| Tauri | 113598 | ✅ Apache-2.0 | Web-UI в desktop-оболочке; лаунчер/редактор |
| Dioxus | 40155 | ✅ Apache-2.0 | Rust web/desktop UI; лаунчер |
| iced | 32277 | ✅ MIT | Rust retained UI; инструменты |
| WebUI | 4667 | ✅ MIT | Мини-обёртка над системным браузером |
| Xilem | 5644 | ✅ Apache-2.0 | Экспериментальный Rust UI |
| Makepad | 7660 | ✅ MIT | Shader-driven UI; стилизованный HUD |
| Freya | 3509 | ✅ MIT | Dioxus-based native UI |
| litehtml | 2507 | ✅ BSD-3 | HTML/CSS-рендер без виджетов; референс CSS-подмножества |
| Slint | 24983 | ❌ GPL-3.0 / Royalty-free / Commercial | Не встраивать в Apache-2.0 движок без юридического решения |

## Глубокие заметки

### 10.1 RobustToolbox / Space Station 14

- XAML отделяет структуру от логики; `StyleClass` + stylesheet задают вид, а не пиксели в коде.
- Layout-контейнеры (box/grid/margin) и min size; стили наследуются и переопределяются.
- Прототипы контента (YAML) задают данные; UI читает их, моды переопределяют.
- Лицензия: MIT для кода после 2019-03-13, GPLv3 для более раннего, ассеты CC-BY-SA-3.0 — при
  переносе кода проверять дату и файл.
- Для OnCraft: прямой образец для `oncraft.ui-document` v3 (style classes + stylesheet) и для
  экрана настроек.

### 10.2 Godot `Control`/`Theme`

- `Control` + `Theme` + `StyleBox` (flat/texture/empty); theme types, theme overrides, наследование.
- Контейнеры (`VBoxContainer`, `GridContainer`, `MarginContainer`) считают min/preferred size;
  `size_flags` управляет растяжением.
- Focus neighbors + focus mode + gamepad/keyboard-навигация; modal/popup.
- Локализация: текст измеряется после перевода; autowrap и ellipsis.
- Для OnCraft: модель тем и контейнеров; код Godot (MIT) можно читать, но зависимость не нужна.

### 10.3 libGDX `scene2d.ui`

- `Stage` → `Actor`-дерево; `Table` — layout; `Skin` — стили и drawable; `NinePatch` — рамки.
- Простой и предсказуемый; легко переносится на Kotlin/Compose-понятия.
- Для OnCraft: ближайший аналог, если делать retained UI на JVM; для native — модель Table/Skin.

### 10.4 RmlUi

- HTML/CSS-подмножество (RCSS): селекторы, box model, flex; без JS.
- Data bindings (data model) для live-значений; собственный font/text engine.
- Для OnCraft: референс, если ui-document пойдёт в сторону CSS-подмножества; интеграция C++ тяжёлая,
  но идеи и тесты полезны.

### 10.5 osu!framework

- `Drawable`/`CompositeDrawable` — дерево; `ScreenStack` — экраны и переходы; `Bindable` —
  реактивность.
- Layout: grid/flow; загрузка ресурсов и жизненный цикл экрана.
- Для OnCraft: модель экранного стека (HUD → pause → settings → modal) и реактивных значений.

### 10.6 OpenRA, OpenTTD, OpenRCT2

- OpenRA: chrome-layout YAML на мод; виджеты описываются данными, а не кодом.
- OpenTTD: `NWidget` — вложенное дерево с min/max size; ручной layout, но очень предсказуемый.
- OpenRCT2: окна/виджеты + colour themes; тема меняет палитру без правок кода.
- Для OnCraft: data-driven chrome, сменные палитры, hotkey hints в подсказках.

### 10.7 Ren'Py

- Screen language: `screen`, `vbox`/`hbox`/`grid`, `text`, `imagebutton`; styles и style inheritance.
- Экран — данные; логика в Python-функциях; локализация и длинные переводы.
- Для OnCraft: диалоги, меню и журнал как декларативные экраны; Python не тащить.

## Что это значит для OnCraft

### Текущее состояние

- `:ui-desktop` — Compose; `oncraft.ui-document` v2 — native overlay с темами-палитрами; `ui-web`
  B8 — HTML/React HUD.
- Нет общих токенов (цвета, типографика, отступы) между тремя поверхностями.
- В ui-document нет style classes и типографики; нет focus/navigation-модели; экран настроек
  управления не использует query API `:input-actions`.

### v3 `oncraft.ui-document` (следующий шаг)

Предлагаемая схема; v1/v2 продолжают читаться:

- document-level `styleClasses`: `{ "hud.label": { "font": "body", "size": 14, "color": "#...",
  "align": "start", "padding": [4, 8] } }`;
- `class` на screen/window/panel/label/button; класс наследуется, локальные поля переопределяют;
- типографика: роли `title`/`body`/`mono`, weight, letterSpacing, lineHeight; перенос и ellipsis;
- layout: `gap`, `padding`, `minWidth`/`minHeight`, `grow`, `align`; без абсолютных координат там,
  где нужен адаптив;
- состояния: `normal`/`hover`/`active`/`disabled`/`focus` (сейчас есть семантические стили текста,
  но не состояния).

### Общие токены

Один JSON (или YAML) — источник цветов, типографики, spacing и радиусов. Из него:

- native: палитра и стили ui-document;
- Compose: `MaterialTheme`/кастомные tokens;
- web: CSS variables для B8.

Это устраняет расхождение «в вебе красиво, в native иначе».

### Native text и layout

- `cosmic-text` для shaping, line breaking, fallback-шрифтов, CJK/RTL.
- `taffy` для flex/grid; min/preferred size; измерение текста до layout.
- Не фиксировать ширины под английский; тестировать длинные переводы (немецкий, русский) и CJK.

### Focus, navigation и экраны

- Focus ring, `focusNeighbors`, gamepad/keyboard, dead zones; modal stack.
- Экранный стек: HUD → pause → settings → confirm; не терять ввод при смене контекста
  (`:input-actions` уже даёт стек контекстов).
- Экран настроек: `bindingsFor`/`actionsUsing`/`currentBindingFor`/`findConflicts`, слоты
  `PRIMARY`/`SECONDARY`/`GAMEPAD`, типы `FIXED`/`HIDDEN`/`ASSIGNABLE`.
- Native inspector: physical keys (`physical:KeyW`), иначе на AZERTY/Dvorak будут расхождения.

### Что не делать

- Не строить весь HUD на immediate mode (imgui/egui): сложно стилизовать, тестировать и
  локализовать; оставить для debug/tools.
- Не хардкодить пиксели и цвета по виджетам; не дублировать правила в web/native/Compose.
- Не тащить GPL-код; не добавлять Slint без юридического решения.
- Не смешивать игровые правила с UI: данные — из `FlightSession`/render contract.

## Лицензии

### Можно брать код (✅)

Dear ImGui, egui, Nuklear, raygui, LVGL, RmlUi, MyGUI, CEGUI, libGDX, Myra, Gum, Jewel,
Compose Multiplatform, Godot, Tauri, Dioxus, iced, WebUI, Xilem, Makepad, Freya, litehtml,
nanovg, taffy, clay, Yoga, cosmic-text, KorGE (по библиотекам), LittleKt, Space Station 14 и
RobustToolbox (код после 2019-03-13), Daemon, Ren'Py, osu! и osu!framework.

### Только clean-room (⚠️)

Endless Sky, Naev, Pioneer, FreeOrion, Freeciv, OpenRA, 0 A.D., Warzone 2100, Wesnoth, OpenTTD,
OpenRCT2, Mindustry, Egregoria, OpenMW, Veloren, Flare, DCSS, Shattered Pixel Dungeon,
Unvanquished, SuperTuxKart, FlightGear, Luanti, EasyRPG, SuperTux, Cockatrice.

### Особые случаи

- **RobustToolbox**: MIT после 2019-03-13, GPLv3 до; ассеты CC-BY-SA-3.0. При переносе файла
  проверять его происхождение.
- **Unciv**: MPL-2.0 — file-level copyleft; идеи можно, файлы в Apache-2.0-проект не копировать.
- **Cataclysm-DDA**: CC-BY-SA-3.0 для кода — не permissive.
- **Slint**: GPL-3.0 / Royalty-free / Commercial; royalty-free разрешает proprietary
  desktop/mobile/web, но не embedded. Для Apache-2.0-движка — только после юридического решения.
- **Ассеты игр** почти всегда CC-BY-SA/CC-BY, даже если код GPL/MIT; проверять отдельно.

## Итог

Top-5 для OnCraft по соотношению «лицензия + качество + применимость»:

1. **RobustToolbox/SS14** (MIT) — архитектура UI: style classes, stylesheet, XAML.
2. **Godot `Theme`/`Control`** (MIT) — темизация, контейнеры, focus neighbors.
3. **libGDX `scene2d.ui`** (Apache-2.0) — простой retained UI и Kotlin-пример.
4. **osu!framework** (MIT) — экранный стек, layout, жизненный цикл.
5. **RmlUi + taffy + cosmic-text** (MIT/Apache) — CSS-подход и практичный native layout/text.

Ближайшие действия: v3 style classes, общие токены, `cosmic-text`/`taffy`, focus/navigation и
экран настроек на query API. Это даёт видимый прирост без смены архитектуры и без copyleft-
зависимостей.

## Ссылки

- [Space Station 14](https://github.com/space-wizards/space-station-14) ·
  [RobustToolbox](https://github.com/space-wizards/RobustToolbox) ·
  [legal.md](https://github.com/space-wizards/RobustToolbox/blob/master/legal.md)
- [Godot](https://github.com/godotengine/godot) ·
  [libGDX](https://github.com/libgdx/libgdx) ·
  [osu!framework](https://github.com/ppy/osu-framework)
- [RmlUi](https://github.com/mikke89/RmlUi) ·
  [taffy](https://github.com/DioxusLabs/taffy) ·
  [cosmic-text](https://github.com/pop-os/cosmic-text) ·
  [clay](https://github.com/nicbarker/clay)
- [Ren'Py](https://github.com/renpy/renpy) ·
  [OpenRA](https://github.com/OpenRA/OpenRA) ·
  [OpenTTD](https://github.com/OpenTTD/OpenTTD) ·
  [OpenRCT2](https://github.com/OpenRCT2/OpenRCT2)
- [Dear ImGui](https://github.com/ocornut/imgui) ·
  [egui](https://github.com/emilk/egui) ·
  [LVGL](https://github.com/lvgl/lvgl) ·
  [MyGUI](https://github.com/MyGUI/mygui) ·
  [CEGUI](https://github.com/cegui/cegui)
- [Unciv](https://github.com/yairm210/Unciv) ·
  [Mindustry](https://github.com/Anuken/Mindustry) ·
  [Veloren](https://github.com/veloren/veloren) ·
  [OpenMW](https://github.com/OpenMW/openmw)
