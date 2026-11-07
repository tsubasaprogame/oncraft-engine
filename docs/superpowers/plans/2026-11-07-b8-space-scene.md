# B8 Space Scene Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить в B8 интерактивную космическую сцену с минималистичным HUD, не меняя живые клиенты.

**Architecture:** Одна HTML-страница содержит городскую и космическую сцены внутри `.frame`. Общий `openBuilding()` продолжает управлять разделами, а небольшой набор `space*` функций управляет только демонстрационным состоянием полёта.

**Tech Stack:** HTML, CSS, SVG, vanilla JavaScript, InAppBrowser DOM checks.

## Global Constraints

- Изменяется только `ui-web/prototypes/city-command-center-v8.html` и этот датированный design/plan.
- Не создавать параллельные макеты; не менять save/render/interface v1.
- Не менять `ui-web/src` и LWJGL.
- Коммиты и push не выполнять без отдельного запроса владельца.

---

### Task 1: Сцены и визуальный HUD

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html`

**Interfaces:**
- Produces: `enterSpace(): void`, `landOnEarth(): void`, `selectSpaceTarget(id: string): void`.
- DOM: `#city-scene`, `#space-scene`, `#space-target-card`, `#space-autopilot`, `#turn-action`, `#context-action`.

- [ ] **Step 1: Добавить стили космоса**

Добавить отдельный `<style>` после существующих стилей. Ключевые классы: `.space-scene`, `.space-art`, `.space-object`, `.player-flight-ship`, `.space-vitals`, `.space-target-card`, `.weapon-dock`, `.space-route`. Использовать существующие `--accent`, `--ink`, `--muted`, `--line`; интерактивные SVG-группы снабдить `:focus-visible`.

- [ ] **Step 2: Добавить SVG-сцену**

Создать `#space-scene` после городской сцены. SVG содержит звёзды, Землю, корабль игрока и корабли `meridian`, `warden`. Каждая цель — `<g role="button" tabindex="0" data-space-target="...">` с `onclick="selectSpaceTarget(...)"` и обработкой Enter/Space.

- [ ] **Step 3: Добавить переключение сцен**

```js
let viewMode='city',selectedSpaceTarget='earth',autopilotTarget=null,targetHull=64;
function enterSpace(){viewMode='space';closeBuilding();document.getElementById('city-scene').classList.add('hidden');document.getElementById('space-scene').classList.remove('hidden');document.querySelector('.system strong').textContent='Сол';document.querySelector('.system span').textContent='/ окрестности Земли';syncSpaceUi();}
function landOnEarth(){viewMode='city';closeBuilding();document.getElementById('space-scene').classList.add('hidden');document.getElementById('city-scene').classList.remove('hidden');document.querySelector('.system strong').textContent='Земля';document.querySelector('.system span').textContent='/ столичный сектор';syncSpaceUi();}
```

Привязать «На орбиту» к `enterSpace()`, а контекстную кнопку — к `landOnEarth()`.

### Task 2: Цели и действия

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html`

**Interfaces:**
- Produces: `spaceAutopilot(): void`, `scanSpaceTarget(): void`, `talkToTarget(): void`, `fireSpaceWeapon(slot: number): void`, `syncSpaceUi(): void`.

- [ ] **Step 1: Реализовать модель демонстрационных целей**

```js
const spaceTargets={earth:{name:'Земля',kind:'Планета · Содружество',distance:'12 400 км',action:'Посадка'},meridian:{name:'«Меридиан»',kind:'Торговое судно',distance:'8 240 км',action:'Связаться'},warden:{name:'Страж-7',kind:'Патрульный корвет',distance:'5 780 км',action:'Связаться'}};
```

`selectSpaceTarget(id)` обновляет `selectedSpaceTarget`, CSS `.selected`, заголовок, тип, дистанцию и действия без перерисовки общей навигации.

- [ ] **Step 2: Реализовать действия**

Автопилот устанавливает `autopilotTarget` и показывает `#space-autopilot`; повторный выбор отменяет маршрут. Сканирование вызывает `showToast()` с параметрами выбранной цели. Разговор использует существующий popover и диалоговые стили. Посадка доступна только для `earth`.

- [ ] **Step 3: Реализовать оружие**

`fireSpaceWeapon(slot)` проверяет, что выбран корабль, уменьшает `targetHull` на 6 или 9, обновляет полосу прочности и сообщает результат. Для Земли оружие не активно.

### Task 3: Общие разделы, клавиатура и проверка

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html`

**Interfaces:**
- Consumes: существующие `openBuilding(id)`, `closeBuilding()`, `skipTurn()`, `showToast(message)`.
- Produces: корректная работа общих разделов в `viewMode==='space'`.

- [ ] **Step 1: Синхронизировать общие элементы**

`syncSpaceUi()` меняет подпись завершения хода на «Завершить ход» и контекстную кнопку на «К Земле»/«Посадить корабль». Нижние `.utility`, меню и popover остаются общими. `skipTurn()` дополнительно обновляет автопилот в демонстрационном состоянии.

- [ ] **Step 2: Добавить клавиши**

В существующем keydown-обработчике: при отсутствии открытого popover, меню и текстового ввода `Space` вызывает `skipTurn()`; клавиши `1` и `2` вызывают `fireSpaceWeapon(1/2)` только в космосе.

- [ ] **Step 3: Проверить в браузере**

Открыть B8, нажать «На орбиту», выбрать все цели, включить/отменить автопилот, сканировать, открыть разговор, выстрелить, открыть новости/корабль/журнал/галактику, завершить ход кнопкой и Space, вернуться на Землю. Ожидаемый результат: действия видимы, консоль без ошибок, `document.documentElement.scrollWidth <= innerWidth` на широкой и компактной ширине.

- [ ] **Step 4: Проверить diff**

Run: `git diff --check -- ui-web/prototypes/city-command-center-v8.html docs/superpowers/specs/2026-11-07-b8-space-scene-design.md docs/superpowers/plans/2026-11-07-b8-space-scene.md`
Expected: пустой вывод и код 0.
