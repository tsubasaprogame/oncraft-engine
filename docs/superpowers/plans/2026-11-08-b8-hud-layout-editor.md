# B8 HUD Layout Editor Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Прижать завершение хода вправо на обеих сценах, убрать лишний космический HUD, починить подсказки и добавить сохраняемое свободное/доковое перемещение иконок в редакторе B8.

**Architecture:** Чистый UMD-модуль `b8-hud-layout.cjs` хранит и нормализует единственную модель `{ version, docked, free }`; он не знает о DOM. Эталонный HTML отображает модель, перемещая существующие кнопки между нижней навигацией и свободным слоем, а редактор использует Pointer Events и сохраняет только завершённый жест. CSS отвечает за компоновку и видимость подсказок без нового JavaScript-tooltip.

**Tech Stack:** Автономный HTML/CSS/JavaScript, Node `node:test`, Playwright, существующий Vite-сервер `ui-web`.

## Global Constraints

- Изменять только B8 в `ui-web/prototypes`, его unit-тесты и E2E-тесты; живой `ui-web/src`, CoreLib, игровые правила, API, стенд, save и Interface Document не трогать.
- Основной и единственный эталон UI: `ui-web/prototypes/city-command-center-v8.html`; новых макетов не создавать.
- Использовать ключ `b8:hud-layout:v1`; раскладка общая для планеты и космоса, не зависит от расы и не входит в игровой save.
- Перемещаются только `.utility.icon-button[data-utility]`; меню, `#turn-action`, `#context-action` и другие действия не перемещаются.
- `#context-action`, `.space-mode`, `.space-hint` скрыты; `enterSpace()` и `landOnEarth()` сохраняются.
- Субагентов не использовать. Работать в текущем linked worktree, ветку не менять, merge/push не выполнять.

## File Structure

- Create `ui-web/prototypes/b8-hud-layout.cjs`: чистая нормализация, reducer и версионированное хранилище раскладки.
- Create `ui-web/prototypes/tests/b8-hud-layout.test.cjs`: unit-проверки модели и отказоустойчивости хранилища.
- Modify `ui-web/prototypes/city-command-center-v8.html`: статический HUD, свободный слой, редактор и Pointer Events.
- Modify `ui-web/e2e/b8-space-hud-declutter.spec.ts`: новая геометрия обеих сцен и tooltip.
- Create `ui-web/e2e/b8-hud-layout-editor.spec.ts`: реальные drag-жесты, сохранение, сброс и отсутствие случайного click.
- Modify `ui-web/e2e/b8-adaptive-palettes.spec.ts`, `b8-space-catalog.spec.ts`, `b8-space-theme.spec.ts`, `b8-ui-settings.spec.ts`: переходы через существующие функции вместо скрытой кнопки; настройки проверяются через состояние, а не скрытый текст.

---

### Task 1: Чистая модель раскладки

**Files:**
- Create: `ui-web/prototypes/b8-hud-layout.cjs`
- Create: `ui-web/prototypes/tests/b8-hud-layout.test.cjs`

**Interfaces:**
- Produces: `STORAGE_KEY`, `defaultLayout(ids)`, `normalizeLayout(value, ids)`, `reduceLayout(layout, ids, change)`, `createStore({ ids, storage })`.
- `change`: `{ type: 'dock', id, index }`, `{ type: 'free', id, x, y }` или `{ type: 'reset', id }`.
- `createStore` возвращает `{ get(), update(change) }`; `get()` возвращает снимок, `update()` нормализует, сохраняет и возвращает снимок.

- [ ] **Step 1: Написать failing unit-тесты**

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const { STORAGE_KEY, defaultLayout, normalizeLayout, reduceLayout, createStore } = require('../b8-hud-layout.cjs')

const ids = ['news', 'search', 'ship', 'inventory']
function memoryStorage() {
  const values = new Map()
  return { getItem: key => values.get(key) || null, setItem: (key, value) => values.set(key, value), value: key => values.get(key) }
}

test('default and malformed storage contain every known icon exactly once', () => {
  assert.deepEqual(defaultLayout(ids), { version: 1, docked: ids, free: {} })
  const normalized = normalizeLayout({ version: 1, docked: ['ship', 'ship', 'unknown'], free: { news: { x: 2, y: -1 }, ship: { x: 0.2, y: 0.2 }, bad: { x: 0, y: 0 }, inventory: { x: 'bad', y: 0 } } }, ids)
  assert.deepEqual(normalized, { version: 1, docked: ['ship', 'search', 'inventory'], free: { news: { x: 1, y: 0 } } })
  assert.deepEqual(normalizeLayout('{bad', ids), defaultLayout(ids))
})

test('dock reorders without duplicates and free returns to the dock', () => {
  const initial = defaultLayout(ids)
  const moved = reduceLayout(initial, ids, { type: 'dock', id: 'news', index: 3 })
  assert.deepEqual(moved.docked, ['search', 'ship', 'inventory', 'news'])
  const freed = reduceLayout(moved, ids, { type: 'free', id: 'ship', x: 0.4, y: 0.3 })
  assert.deepEqual(freed.docked, ['search', 'inventory', 'news'])
  assert.deepEqual(freed.free.ship, { x: 0.4, y: 0.3 })
  const docked = reduceLayout(freed, ids, { type: 'dock', id: 'ship', index: 0 })
  assert.deepEqual(docked.docked, ['ship', 'search', 'inventory', 'news'])
  assert.deepEqual(docked.free, {})
})

test('reset inserts before the next default sibling without resetting custom order', () => {
  const custom = { version: 1, docked: ['inventory', 'news'], free: { ship: { x: 0.5, y: 0.5 }, search: { x: 0.2, y: 0.2 } } }
  const reset = reduceLayout(custom, ids, { type: 'reset', id: 'ship' })
  assert.deepEqual(reset.docked, ['ship', 'inventory', 'news'])
  assert.deepEqual(reset.free, { search: { x: 0.2, y: 0.2 } })
  const last = reduceLayout(reset, ids, { type: 'reset', id: 'inventory' })
  assert.deepEqual(last.docked, ['ship', 'news', 'inventory'])
})

test('store persists snapshots and denied storage remains usable', () => {
  const storage = memoryStorage()
  const store = createStore({ ids, storage })
  store.update({ type: 'free', id: 'news', x: 0.25, y: 0.75 })
  assert.deepEqual(createStore({ ids, storage }).get().free.news, { x: 0.25, y: 0.75 })
  assert.equal(JSON.parse(storage.value(STORAGE_KEY)).version, 1)
  const denied = createStore({ ids, storage: { getItem() { throw new Error('denied') }, setItem() { throw new Error('denied') } } })
  assert.doesNotThrow(() => denied.update({ type: 'dock', id: 'news', index: 2 }))
  assert.deepEqual(denied.get().docked, ['search', 'ship', 'news', 'inventory'])
})
```

- [ ] **Step 2: Запустить тест и подтвердить FAIL**

Run: `node --test prototypes/tests/b8-hud-layout.test.cjs` from `ui-web`.
Expected: FAIL `Cannot find module '../b8-hud-layout.cjs'`.

- [ ] **Step 3: Реализовать модуль целиком**

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8HudLayout = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const STORAGE_KEY = 'b8:hud-layout:v1'
  const clamp01 = value => Math.max(0, Math.min(1, Number.isFinite(Number(value)) ? Number(value) : 0))
  const defaultLayout = ids => ({ version: 1, docked: [...ids], free: {} })

  function normalizeLayout(value, ids) {
    const known = new Set(ids), docked = [], free = {}
    if (value && value.version === 1 && Array.isArray(value.docked)) {
      for (const id of value.docked) if (known.has(id) && !docked.includes(id)) docked.push(id)
    }
    if (value && value.version === 1 && value.free && typeof value.free === 'object' && !Array.isArray(value.free)) {
      for (const [id, point] of Object.entries(value.free)) {
        if (!known.has(id) || docked.includes(id) || !point || !Number.isFinite(Number(point.x)) || !Number.isFinite(Number(point.y))) continue
        free[id] = { x: clamp01(point.x), y: clamp01(point.y) }
      }
    }
    for (const id of ids) if (!docked.includes(id) && !free[id]) docked.push(id)
    return { version: 1, docked, free }
  }

  function reduceLayout(layout, ids, change) {
    const current = normalizeLayout(layout, ids)
    if (!ids.includes(change.id) || !['dock', 'free', 'reset'].includes(change.type)) return current
    const docked = current.docked.filter(id => id !== change.id), free = { ...current.free }
    delete free[change.id]
    if (change.type === 'free') free[change.id] = { x: clamp01(change.x), y: clamp01(change.y) }
    else {
      let index = docked.length
      if (change.type === 'dock') index = Math.max(0, Math.min(docked.length, Math.trunc(Number(change.index) || 0)))
      else {
        const next = ids.slice(ids.indexOf(change.id) + 1).find(id => docked.includes(id))
        if (next) index = docked.indexOf(next)
      }
      docked.splice(index, 0, change.id)
    }
    return normalizeLayout({ version: 1, docked, free }, ids)
  }

  function createStore({ ids, storage }) {
    let current
    try { current = normalizeLayout(JSON.parse(storage?.getItem(STORAGE_KEY) || 'null'), ids) }
    catch { current = defaultLayout(ids) }
    const snapshot = () => ({ version: 1, docked: [...current.docked], free: Object.fromEntries(Object.entries(current.free).map(([id, point]) => [id, { ...point }])) })
    return {
      get: snapshot,
      update(change) {
        current = reduceLayout(current, ids, change)
        try { storage?.setItem(STORAGE_KEY, JSON.stringify(current)) } catch { /* HUD remains usable. */ }
        return snapshot()
      },
    }
  }
  return { STORAGE_KEY, defaultLayout, normalizeLayout, reduceLayout, createStore }
})
```

- [ ] **Step 4: Запустить unit-тесты**

Run: `node --test prototypes/tests/b8-hud-layout.test.cjs`
Expected: 4 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-hud-layout.cjs ui-web/prototypes/tests/b8-hud-layout.test.cjs
git commit -m "Add B8 HUD layout model"
```

---

### Task 2: Правая кнопка хода, чистый HUD и видимые подсказки

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:130-147`
- Modify: `ui-web/e2e/b8-space-hud-declutter.spec.ts`
- Modify: `ui-web/e2e/b8-adaptive-palettes.spec.ts`
- Modify: `ui-web/e2e/b8-space-catalog.spec.ts`
- Modify: `ui-web/e2e/b8-space-theme.spec.ts`
- Modify: `ui-web/e2e/b8-ui-settings.spec.ts`

**Interfaces:**
- Consumes: существующие глобальные `enterSpace()` и `landOnEarth()`.
- Produces: единая flex-полоса; `#turn-action` справа; breakpoint 760 px одновременно включает прокрутку `.utilities` и отключает CSS-tooltip.

- [ ] **Step 1: Переписать E2E геометрии и tooltip как failing test**

Заменить содержимое `b8-space-hud-declutter.spec.ts` на:

```ts
import { expect, test, type Page } from '@playwright/test'
const prototype = '/prototypes/city-command-center-v8.html'
async function enterSpace(page: Page) {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('#space-scene')).toBeVisible()
}
async function visibleBox(page: Page, selector: string) {
  const locator = page.locator(selector)
  await expect(locator).toBeVisible()
  return (await locator.boundingBox())!
}
test('turn action stays right and space noise is hidden on both scenes', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1024, height: 768 }, { width: 800, height: 700 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await enterSpace(page)
    for (const scene of ['space', 'city']) {
      if (scene === 'city') await page.evaluate(() => (window as any).eval('landOnEarth()'))
      await expect(page.locator('#context-action')).toBeHidden()
      await expect(page.locator('.space-mode')).toBeHidden()
      await expect(page.locator('.space-hint')).toBeHidden()
      const bottom = await visibleBox(page, '.city-bottom')
      const turn = await visibleBox(page, '#turn-action')
      expect(turn.x + turn.width).toBeGreaterThan(bottom.x + bottom.width - 70)
      expect(await page.locator('.city-bottom').evaluate(el => getComputedStyle(el).display)).toBe('flex')
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    }
    if (viewport.width === 1440) {
      await page.evaluate(() => (window as any).eval('enterSpace()'))
      await page.screenshot({ path: 'test-results/visual/b8-space-hud-right-turn.png', fullPage: true, animations: 'disabled' })
    }
  }
})
test('scanner tooltip is visible and unclipped above the dock', async ({ page }) => {
  for (const width of [1440, 1024, 800]) {
    await page.setViewportSize({ width, height: 900 })
    await enterSpace(page)
    const scanner = page.locator('[data-utility="scanner"]')
    await scanner.hover()
    await expect(scanner).toHaveCSS('overflow', 'visible')
    await expect.poll(() => scanner.evaluate(el => getComputedStyle(el, '::after').opacity)).toBe('1')
    const geometry = await scanner.evaluate(el => {
      const rect = el.getBoundingClientRect(), frame = document.querySelector('.frame')!.getBoundingClientRect()
      const style = getComputedStyle(el, '::after'), bottom = document.querySelector('.city-bottom')!
      const height = parseFloat(style.height) + parseFloat(style.paddingTop) + parseFloat(style.paddingBottom) + parseFloat(style.borderTopWidth) + parseFloat(style.borderBottomWidth)
      return { frameTop: frame.top, tooltipTop: rect.top - 8 - height, dockOverflow: getComputedStyle(bottom).overflowX }
    })
    expect(geometry.tooltipTop).toBeGreaterThanOrEqual(geometry.frameTop)
    expect(geometry.dockOverflow).toBe('visible')
  }
  await page.setViewportSize({ width: 390, height: 844 })
  const utilities = page.locator('.city-bottom .utilities')
  expect(await utilities.evaluate(el => getComputedStyle(el).overflowX)).toBe('auto')
  expect(await page.locator('[data-utility="scanner"]').evaluate(el => getComputedStyle(el, '::after').display)).toBe('none')
})
```

- [ ] **Step 2: Обновить существующие переходы до запуска**

Во всех пяти затронутых E2E заменить клики по скрытой кнопке только там, где прежняя сцена известна:

```ts
// city -> space
await page.evaluate(() => (window as any).eval('enterSpace()'))
// space -> city
await page.evaluate(() => (window as any).eval('landOnEarth()'))
```

В `b8-ui-settings.spec.ts` скрытый `.space-hint` больше не используется как видимый индикатор hot apply:

```ts
expect(await page.evaluate(() => (window as any).B8UI.get().config.text.space.courseHint)).toBe('Новый порядок управления')
await expect(page.locator('.space-hint')).toBeHidden()
// После импорта и reload:
expect(await page.evaluate(() => (window as any).B8UI.get().config.text.space.courseHint)).toBe('Переносимый текст')
```

- [ ] **Step 3: Запустить узкий E2E и подтвердить FAIL**

Run: `npx playwright test e2e/b8-space-hud-declutter.spec.ts`
Expected: FAIL: `#context-action` видим и городская полоса `grid`.

- [ ] **Step 4: Добавить финальный CSS после существующих правил**

```css
/* B8 · единый нижний HUD и видимые подсказки. */
.city-bottom,.frame.space-active .city-bottom{display:flex;align-items:center;gap:14px;overflow:visible;scrollbar-width:none}
.city-bottom .location-status,.city-bottom .utilities,.city-bottom .flight-actions,
.frame.space-active .city-bottom .location-status,.frame.space-active .city-bottom .utilities,.frame.space-active .city-bottom .flight-actions{flex:0 0 auto;justify-self:auto}
.city-bottom .utilities,.frame.space-active .city-bottom .utilities{min-width:max-content;overflow:visible;padding:0}
.city-bottom .flight-actions,.frame.space-active .city-bottom .flight-actions{margin-left:auto}
#context-action,.space-mode,.space-hint{display:none!important}
@media(max-width:760px){
  .city-bottom,.frame.space-active .city-bottom{gap:8px;overflow:visible}
  .city-bottom .utilities,.frame.space-active .city-bottom .utilities{min-width:0;flex:1 1 auto;overflow-x:auto;overflow-y:hidden;padding:0 6px;scrollbar-width:none}
  .city-bottom .utilities::-webkit-scrollbar{display:none}
  .icon-button:after{display:none}
}
```

- [ ] **Step 5: Запустить затронутые E2E**

Run: `npx playwright test e2e/b8-space-hud-declutter.spec.ts e2e/b8-adaptive-palettes.spec.ts e2e/b8-space-catalog.spec.ts e2e/b8-space-theme.spec.ts e2e/b8-ui-settings.spec.ts`
Expected: все выбранные тесты PASS; скриншоты созданы, документ не переполняется.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-space-hud-declutter.spec.ts ui-web/e2e/b8-adaptive-palettes.spec.ts ui-web/e2e/b8-space-catalog.spec.ts ui-web/e2e/b8-space-theme.spec.ts ui-web/e2e/b8-ui-settings.spec.ts
git commit -m "Align B8 turn controls and fix dock tooltips"
```

---

### Task 3: DOM-отображение и перетаскивание в редакторе

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:7-10,412-414,882-896,1266-1270`
- Create: `ui-web/e2e/b8-hud-layout-editor.spec.ts`

**Interfaces:**
- Consumes: `B8HudLayout.createStore({ ids, storage })`, `get()`, `update(change)` из Task 1; существующие `b8EditorMode`, `setB8EditorMode()`, `refreshB8EditorControls()`.
- Produces: `renderHudLayout()`, `startHudUtilityDrag(event, id)`, `resetSelectedHudUtility()`, `cancelHudUtilityDrag()`; выбранная иконка `selectedHudUtility`.

- [ ] **Step 1: Написать failing E2E для реальных жестов**

Создать `b8-hud-layout-editor.spec.ts`:

```ts
import { expect, test, type Page } from '@playwright/test'
const prototype = '/prototypes/city-command-center-v8.html'
async function editor(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
}
async function center(page: Page, selector: string) {
  const box = (await page.locator(selector).boundingBox())!
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 }
}
test('free placement persists, normal click works and reset restores the dock', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="search"]'), frame = (await page.locator('.frame').boundingBox())!
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.46, frame.y + frame.height * 0.38, { steps: 8 })
  await page.mouse.up()
  const search = page.locator('[data-utility="search"]')
  await expect(search).toHaveClass(/hud-free-icon/)
  await expect(page.locator('#popover')).toBeHidden()
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeTruthy()
  await page.reload()
  await expect(search).toHaveClass(/hud-free-icon/)
  await search.click()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'search')
  await page.locator('#popover .close').click()
  await editor(page)
  await search.click()
  await page.locator('#editor-reset-utility').click()
  await expect(search).not.toHaveClass(/hud-free-icon/)
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeUndefined()
})
test('dock drop shifts siblings and free icon can return without firing its action', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="news"]'), to = await center(page, '[data-utility="pilots"]')
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(to.x + 8, to.y, { steps: 8 })
  await page.mouse.up()
  const order = await page.locator('.utilities [data-utility]').evaluateAll(nodes => nodes.map(node => node.getAttribute('data-utility')))
  expect(order.indexOf('news')).toBeGreaterThan(order.indexOf('ship'))
  expect(order.indexOf('news')).toBeLessThanOrEqual(order.indexOf('pilots'))
  await expect(page.locator('#popover')).toBeHidden()
  expect(new Set(order).size).toBe(order.length)
})
```

- [ ] **Step 2: Запустить E2E и подтвердить FAIL**

Run: `npx playwright test e2e/b8-hud-layout-editor.spec.ts`
Expected: FAIL: кнопка редактора не включает drag, `.hud-free-icon` и `#editor-reset-utility` отсутствуют.

- [ ] **Step 3: Подключить модель, свободный слой, кнопку сброса и CSS**

Добавить перед остальными prototype-скриптами:

```html
<script src="b8-hud-layout.cjs"></script>
```

Добавить слой перед `#modal-shade`, чтобы он был выше городских hotspot, но ниже shade/popover/weapon tray:

```html
<div id="hud-free-layer" class="hud-free-layer" aria-label="Свободные разделы"></div>
```

Добавить в `#editor-mode-bar` перед кнопкой «Завершить»:

```html
<button id="editor-reset-utility" class="hidden" type="button" onclick="resetSelectedHudUtility()">Сбросить иконку</button>
```

Добавить каждой `.utility.icon-button` обработчик без изменения существующего `onclick`:

```html
onpointerdown="startHudUtilityDrag(event,'news')"
```

Повторить с соответствующим `data-utility` для `search`, `ship`, `pilots`, `inventory`, `journal`, `favorites`, `scanner`, `talk`, `weapons`, `replay`, `galaxy`. Добавить CSS:

```css
.hud-free-layer{position:absolute;z-index:7;inset:0;pointer-events:none}
.hud-free-icon{position:absolute;margin:0;transform:translate(-50%,-50%);pointer-events:auto}
[data-editor-mode="true"] .utility.icon-button{cursor:grab;touch-action:none}
[data-editor-mode="true"] .utility.icon-button.hud-selected{border-color:var(--accent);color:var(--accent);box-shadow:0 0 0 2px rgb(var(--accent-rgb)/.12)}
.utility.icon-button.hud-drag-source{opacity:.35}
.hud-drag-ghost{position:fixed;z-index:100;margin:0;pointer-events:none;opacity:.9;transform:translate(-50%,-50%)}
.city-bottom.hud-drop-target{border-top-color:var(--accent);box-shadow:inset 0 1px 18px rgb(var(--accent-rgb)/.08)}
```

- [ ] **Step 4: Реализовать отображение, выбор, drag, cancel и reset**

Вставить после объявления `b8EditorMode` инициализацию и полный набор функций:

```js
const hudUtilityIds=[...document.querySelectorAll('.utility.icon-button[data-utility]')].map(button=>button.dataset.utility);
let hudLayoutStorage=null;try{hudLayoutStorage=localStorage;}catch{}
const hudLayoutStore=B8HudLayout.createStore({ids:hudUtilityIds,storage:hudLayoutStorage});
let hudLayout=hudLayoutStore.get(),selectedHudUtility='',hudUtilityDrag=null;
function selectHudUtility(id){selectedHudUtility=id;document.querySelectorAll('.utility.icon-button').forEach(button=>button.classList.toggle('hud-selected',b8EditorMode&&button.dataset.utility===id));refreshB8EditorControls();}
function renderHudLayout(){
 const frame=document.querySelector('.frame'),dock=document.querySelector('.city-bottom .utilities'),freeLayer=document.getElementById('hud-free-layer'),rect=frame.getBoundingClientRect();
 for(const id of hudLayout.docked){const button=document.querySelector(`.utility.icon-button[data-utility="${id}"]`);if(!button)continue;dock.append(button);button.classList.remove('hud-free-icon');button.style.left='';button.style.top='';}
 for(const [id,point] of Object.entries(hudLayout.free)){const button=document.querySelector(`.utility.icon-button[data-utility="${id}"]`);if(!button)continue;freeLayer.append(button);button.classList.add('hud-free-icon');const halfX=button.offsetWidth/2/Math.max(1,rect.width),halfY=button.offsetHeight/2/Math.max(1,rect.height),x=Math.max(halfX,Math.min(1-halfX,point.x)),y=Math.max(halfY,Math.min(1-halfY,point.y));button.style.left=`${x*100}%`;button.style.top=`${y*100}%`;}
 document.querySelectorAll('.utility.icon-button').forEach(button=>button.classList.toggle('hud-selected',b8EditorMode&&button.dataset.utility===selectedHudUtility));
}
function hudDockIndex(clientX,draggedId){
 const docked=hudLayout.docked.filter(id=>id!==draggedId);let index=docked.length;
 for(let i=0;i<docked.length;i++){const button=document.querySelector(`.city-bottom .utility.icon-button[data-utility="${docked[i]}"]`);if(!button||button.classList.contains('hidden'))continue;const rect=button.getBoundingClientRect();if(clientX<rect.left+rect.width/2){index=i;break;}}
 return index;
}
function cancelHudUtilityDrag(){
 const drag=hudUtilityDrag;if(!drag)return;
 drag.button.classList.remove('hud-drag-source');drag.button.removeEventListener('pointermove',drag.move);drag.button.removeEventListener('pointerup',drag.finish);drag.button.removeEventListener('pointercancel',drag.cancel);
 if(drag.button.hasPointerCapture(drag.pointerId))drag.button.releasePointerCapture(drag.pointerId);
 drag.ghost?.remove();document.querySelector('.city-bottom').classList.remove('hud-drop-target');hudUtilityDrag=null;renderHudLayout();
}
function startHudUtilityDrag(event,id){
 if(!b8EditorMode||event.button!==0||hudUtilityDrag)return;
 event.preventDefault();selectHudUtility(id);
 const button=event.currentTarget,startRect=button.getBoundingClientRect(),drag={button,id,pointerId:event.pointerId,startX:event.clientX,startY:event.clientY,moved:false,ghost:null,move:null,finish:null,cancel:null};
 hudUtilityDrag=drag;button.setPointerCapture(event.pointerId);
 drag.move=moveEvent=>{
  if(moveEvent.pointerId!==drag.pointerId)return;
  if(!drag.moved&&Math.hypot(moveEvent.clientX-drag.startX,moveEvent.clientY-drag.startY)<4)return;
  if(!drag.moved){drag.moved=true;drag.ghost=button.cloneNode(true);drag.ghost.removeAttribute('id');drag.ghost.removeAttribute('onclick');drag.ghost.removeAttribute('onpointerdown');drag.ghost.classList.remove('hud-free-icon','hud-selected');drag.ghost.classList.add('hud-drag-ghost');document.body.append(drag.ghost);button.classList.add('hud-drag-source');}
  const x=moveEvent.clientX-(drag.startX-(startRect.left+startRect.width/2)),y=moveEvent.clientY-(drag.startY-(startRect.top+startRect.height/2));drag.ghost.style.left=`${x}px`;drag.ghost.style.top=`${y}px`;
  const bottom=document.querySelector('.city-bottom').getBoundingClientRect();document.querySelector('.city-bottom').classList.toggle('hud-drop-target',moveEvent.clientY>=bottom.top&&moveEvent.clientY<=bottom.bottom&&moveEvent.clientX>=bottom.left&&moveEvent.clientX<=bottom.right);
 };
 drag.finish=upEvent=>{
  if(upEvent.pointerId!==drag.pointerId)return;
  const moved=drag.moved,x=upEvent.clientX,y=upEvent.clientY,bottom=document.querySelector('.city-bottom').getBoundingClientRect(),inside=y>=bottom.top&&y<=bottom.bottom&&x>=bottom.left&&x<=bottom.right;
  cancelHudUtilityDrag();
  if(!moved)return;
  if(inside)hudLayout=hudLayoutStore.update({type:'dock',id,index:hudDockIndex(x,id)});
  else{const frame=document.querySelector('.frame').getBoundingClientRect();hudLayout=hudLayoutStore.update({type:'free',id,x:(x-frame.left)/frame.width,y:(y-frame.top)/frame.height});}
  renderHudLayout();selectHudUtility(id);
 };
 drag.cancel=()=>cancelHudUtilityDrag();
 button.addEventListener('pointermove',drag.move);button.addEventListener('pointerup',drag.finish);button.addEventListener('pointercancel',drag.cancel);
}
function resetSelectedHudUtility(){if(!b8EditorMode||!selectedHudUtility)return;hudLayout=hudLayoutStore.update({type:'reset',id:selectedHudUtility});renderHudLayout();selectHudUtility(selectedHudUtility);showToast('Иконка возвращена в нижнюю панель');}
renderHudLayout();
```

В `setB8EditorMode(false)` вызвать `cancelHudUtilityDrag()` и очистить выбор; в `refreshB8EditorControls()` добавить:

```js
document.getElementById('editor-reset-utility').classList.toggle('hidden',!b8EditorMode||!selectedHudUtility);
```

В конце `setB8EditorMode` вызвать `renderHudLayout()`. При выключении дополнительно выполнить:

```js
selectedHudUtility='';
document.querySelectorAll('.hud-selected').forEach(button=>button.classList.remove('hud-selected'));
```

Добавить capturing click на каждую иконку один раз, чтобы редактор и завершённый drag не открывали панель:

```js
for(const button of document.querySelectorAll('.utility.icon-button[data-utility]'))button.addEventListener('click',event=>{
 if(!b8EditorMode)return;
 event.preventDefault();event.stopImmediatePropagation();selectHudUtility(button.dataset.utility);
},true);
```

В существующий resize-listener добавить `renderHudLayout()` после `positionCityScene()`. Обновить подсказку редактора: `ЛКМ — перетаскивание иконок · ПКМ — здания и персонажи`.

- [ ] **Step 5: Запустить новый E2E и unit-модель**

Run: `node --test prototypes/tests/b8-hud-layout.test.cjs && npx playwright test e2e/b8-hud-layout-editor.spec.ts`
Expected: 4 unit и 2 E2E PASS; после drag панель не открывается, после reload позиция сохраняется.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-hud-layout-editor.spec.ts
git commit -m "Add draggable B8 HUD layout editor"
```

---

### Task 4: Полная проверка и визуальная приёмка

**Files:**
- Modify only if a regression is found: files from Tasks 1–3.
- Verify: `ui-web/test-results/visual/b8-space-hud-right-turn.png` and focused editor screenshots.

**Interfaces:**
- Consumes: все интерфейсы Tasks 1–3.
- Produces: проверенный B8 без изменений живого клиента.

- [ ] **Step 1: Проверить cancellation и resize дополнительным E2E**

Добавить в `b8-hud-layout-editor.spec.ts` тест, который начинает drag и отправляет `pointercancel` через существующий Pointer Event, затем проверяет отсутствие `.hud-drag-ghost` и неизменный localStorage:

```ts
test('pointer cancel restores the saved layout and resize keeps free icons reachable', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const search = page.locator('[data-utility="search"]')
  const before = await page.evaluate(() => localStorage.getItem('b8:hud-layout:v1'))
  await search.evaluate(el => el.addEventListener('pointerdown', event => { (window as any).__hudTestPointerId = event.pointerId }, { once: true }))
  const from = await center(page, '[data-utility="search"]')
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(from.x + 140, from.y - 130, { steps: 6 })
  const pointerId = await page.evaluate(() => (window as any).__hudTestPointerId)
  await search.evaluate((el, id) => el.dispatchEvent(new PointerEvent('pointercancel', { pointerId: id, bubbles: true })), pointerId)
  await page.mouse.up()
  await expect(page.locator('.hud-drag-ghost')).toHaveCount(0)
  expect(await page.evaluate(() => localStorage.getItem('b8:hud-layout:v1'))).toBe(before)

  const frame = (await page.locator('.frame').boundingBox())!
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.85, frame.y + frame.height * 0.55, { steps: 6 })
  await page.mouse.up()
  await expect(search).toHaveClass(/hud-free-icon/)
  await page.setViewportSize({ width: 390, height: 844 })
  const iconBox = (await search.boundingBox())!, resizedFrame = (await page.locator('.frame').boundingBox())!
  expect(iconBox.x).toBeGreaterThanOrEqual(resizedFrame.x)
  expect(iconBox.y).toBeGreaterThanOrEqual(resizedFrame.y)
  expect(iconBox.x + iconBox.width).toBeLessThanOrEqual(resizedFrame.x + resizedFrame.width)
  expect(iconBox.y + iconBox.height).toBeLessThanOrEqual(resizedFrame.y + resizedFrame.height)
})
```

- [ ] **Step 2: Запустить полные unit и E2E**

Run: `node --test prototypes/tests/*.test.cjs && npm run test:e2e` from `ui-web`.
Expected: все существующие и новые тесты PASS. Если `multi-client-live` прерывается остановленным Gradle daemon, отдельно повторить `npx playwright test e2e/multi-client-live.spec.ts` и честно записать оба результата.

- [ ] **Step 3: Визуально проверить обе сцены и редактор**

Run: `npx playwright test e2e/b8-space-hud-declutter.spec.ts e2e/b8-hud-layout-editor.spec.ts`
Expected: снимки показывают кнопку хода справа, отсутствие `.space-mode`/`.space-hint`, читаемый tooltip и аккуратную подсветку редактора; на 390 px меню и ход остаются видимыми, прокручивается только `.utilities`.

- [ ] **Step 4: Проверить diff и отсутствие посторонних файлов**

```bash
git diff --check
git status --short
git diff --stat HEAD~4..HEAD
```

Expected: только перечисленные B8/spec/plan/test-файлы; `test-results` игнорируется; живой `ui-web/src` и CoreLib не изменены.

- [ ] **Step 5: Закоммитить финальные проверочные исправления, если они были**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/prototypes/b8-hud-layout.cjs ui-web/prototypes/tests/b8-hud-layout.test.cjs ui-web/e2e/b8-hud-layout-editor.spec.ts ui-web/e2e/b8-space-hud-declutter.spec.ts
git commit -m "Verify B8 HUD layout interactions"
```

Если после Task 3 изменений не было, этот коммит не создавать; итоговый HEAD остаётся коммитом Task 3.
