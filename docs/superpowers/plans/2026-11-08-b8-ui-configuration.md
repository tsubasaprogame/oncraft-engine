# B8 UI Configuration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Починить палитру космического SVG и дать B8 единый редактируемый каталог цветов, текстов, параметров режимов и космических объектов с горячим применением и переносом JSON.

**Architecture:** `b8-ui-config.cjs` хранит только данные; `b8-palette.cjs` превращает их в CSS-токены; `b8-ui-settings.cjs` атомарно проверяет, объединяет, сохраняет, экспортирует и импортирует переопределения. Небольшой адаптер в B8 обновляет открытую сцену, а `b8-space-renderer.cjs` рисует каталог объектов без переноса игровых правил.

**Tech Stack:** Автономный HTML/CSS/JavaScript, CommonJS/UMD, Node `node:test`, Playwright, существующий Vite dev server через Playwright config.

## Global Constraints

- Работа только в `ui-web/prototypes/city-command-center-v8.html` и непосредственно связанных ресурсах/тестах.
- Не изменять live UI, Kotlin, CoreLib, стенд, игровые правила, Render API и Save Format v1.
- Не создавать B9, параллельный HTML, компонентный фреймворк или второй store.
- Сохранить независимые фиксации палитры космоса и планет, автоматические режимы и существующий `localStorage` палитры.
- Не перекрашивать естественные цвета Земли, звёзд, ошибки/опасность и расовые художественные ресурсы.
- Сохранить `navigateTo(...)`, `SoundButton`, существующие ID действий, кликабельные зоны, клавиатурную доступность и текущие взаимодействия.
- Не выполнять массовую переработку монолитного HTML и не добавлять неиспользуемые поля конфигурации.
- Все команды запускать из `C:\Users\User\Documents\kimi\tasks\2026-11-01\00-18-43-82db57cc\oncraft-master-consolidate\ui-web`, если не указан другой каталог.
- Не оставлять самостоятельно запущенный Vite/Node server: Playwright сам запускает и останавливает сервер на `127.0.0.1:4173`.

## File Structure

- Create `ui-web/prototypes/b8-ui-config.cjs` — единственный редактируемый каталог палитр, текстов, параметров режимов и объектов.
- Create `ui-web/prototypes/b8-ui-settings.cjs` — чистая логика overrides, проверки, хранения и JSON; DOM не трогает.
- Create `ui-web/prototypes/b8-space-renderer.cjs` — SVG-разметка существующих типов `planet`, `trader`, `patrol`.
- Modify `ui-web/prototypes/b8-palette.cjs` — построение эффективных токенов из каталога, без дублирования значений.
- Modify `ui-web/prototypes/city-command-center-v8.html` — семантический SVG, адаптер `window.B8UI`, текстовые/CSS bindings и использование каталога.
- Create `ui-web/prototypes/tests/b8-ui-config.test.cjs` — целостность каталога.
- Create `ui-web/prototypes/tests/b8-ui-settings.test.cjs` — merge, validation, persistence и export/import.
- Create `ui-web/prototypes/tests/b8-space-renderer.test.cjs` — стабильная и экранированная SVG-разметка.
- Modify `ui-web/prototypes/tests/b8-palette.test.cjs` — общие и космические токены.
- Create `ui-web/e2e/b8-space-theme.spec.ts` — computed colors SVG и неизменность природных цветов.
- Create `ui-web/e2e/b8-ui-settings.spec.ts` — горячие правки, перенос JSON и сохранение открытой панели.
- Create `ui-web/e2e/b8-space-catalog.spec.ts` — прежние взаимодействия и добавление объекта через каталог.

---

### Task 1: Единый декларативный каталог B8

**Files:**
- Create: `ui-web/prototypes/b8-ui-config.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`

**Interfaces:**
- Consumes: существующие значения из `b8-palette.cjs:9-33` и метаданные из `city-command-center-v8.html:804-821`.
- Produces: браузерный `window.B8UIConfig` и Node `require('../b8-ui-config.cjs')` со структурой `{version, paletteAuto, palettes, spaceTokens, defaults, modes, text, content}`. Каждый `palettes[id]` содержит `{label, icon, tokens}`; каждый `spaceObjects[]` содержит `{id, type, labelKey, kindKey, distanceKm, position, action, hull, maxHull}`.

- [ ] **Step 1: Write the failing test**

Создать `prototypes/tests/b8-ui-config.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')

test('catalog contains every palette, semantic space tokens and metadata', () => {
  assert.equal(config.version, 1)
  assert.deepEqual(Object.keys(config.palettes), [
    'human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green',
  ])
  for (const [id, palette] of Object.entries(config.palettes)) {
    assert.ok(palette.label.length > 0, id)
    assert.equal(typeof palette.tokens['--accent'], 'string', id)
    assert.equal(typeof palette.tokens['--panel'], 'string', id)
  }
  for (const token of [
    '--space-bg', '--space-haze-primary', '--space-haze-secondary',
    '--space-metal-light', '--space-metal-mid', '--space-metal-dark',
    '--space-ship-hull', '--space-ship-shadow', '--space-ship-glass',
  ]) assert.equal(typeof config.spaceTokens[token], 'string', token)
  assert.match(config.paletteAuto.swatch, /linear-gradient/)
})

test('modes, text and space object ids are complete and unique', () => {
  assert.deepEqual(Object.keys(config.modes), ['space', 'city', 'bar', 'government'])
  assert.equal(config.modes.bar.socialDialogueHeight, undefined)
  assert.equal(config.defaults.socialDialogueHeight, 190)
  const objects = config.content.spaceObjects
  assert.deepEqual(objects.map(object => object.id), ['earth', 'meridian', 'warden'])
  assert.equal(new Set(objects.map(object => object.id)).size, objects.length)
  for (const object of objects) {
    assert.ok(['planet', 'trader', 'patrol'].includes(object.type))
    assert.equal(object.action, 'select-space-target')
    assert.ok(Number.isFinite(object.position.x))
    assert.ok(Number.isFinite(object.position.y))
    const [group, key] = object.labelKey.split('.')
    assert.equal(typeof config.text[group][key], 'string')
    const [kindGroup, kindKey] = object.kindKey.split('.')
    assert.equal(typeof config.text[kindGroup][kindKey], 'string')
  }
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `node --test prototypes/tests/b8-ui-config.test.cjs`

Expected: FAIL с `Cannot find module '../b8-ui-config.cjs'`.

- [ ] **Step 3: Write the catalog**

Создать `prototypes/b8-ui-config.cjs`. Комментарий в начале файла: «Редактируйте этот файл для постоянных изменений; временные правки — через B8UI.apply()». Полное содержимое:

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8UIConfig = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  function palette(label, icon, accent, strong, rgb, bg, panel, raised, ink, muted, line, shade) {
    return Object.freeze({
      label,
      icon,
      tokens: Object.freeze({
        '--accent': accent,
        '--accent-strong': strong,
        '--accent-rgb': rgb,
        '--bg': bg,
        '--panel': panel,
        '--panel-raised': raised,
        '--ink': ink,
        '--muted': muted,
        '--line': line,
        '--scene-shade': shade,
        '--danger': '#E87878',
      }),
    })
  }

  const palettes = Object.freeze({
    human: palette('Люди · синий', 'assets/races/icons/v1/human.svg', '#5DA9E9', '#8CC7F5', '93 169 233', '#0B1118', '#101923', '#142231', '#EAF2F8', '#8C9CAE', '#D5E8F522', '#07101B'),
    reglane: palette('Регланы · медь', 'assets/races/icons/v1/reglane.svg', '#E69B63', '#F2BC91', '230 155 99', '#120F0C', '#1B1612', '#251D17', '#F3ECE6', '#A99A8E', '#F1DFCF22', '#120C08'),
    ksi: palette('Кси · зелёный', 'assets/races/icons/v1/ksi.svg', '#82D46E', '#ACE69E', '130 212 110', '#0C110C', '#121A13', '#19241A', '#EDF3EA', '#93A48F', '#DDEDDA22', '#081109'),
    morn: palette('Морн · лаванда', 'assets/races/icons/v1/morn.svg', '#B7B7F2', '#D5D5FA', '183 183 242', '#100F17', '#181722', '#211F2E', '#F0EFF8', '#A19FB5', '#E4E3F522', '#0D0B17'),
    tikhie: palette('Тихие · жёлтый', 'assets/races/icons/v1/tikhie.svg', '#E8CE62', '#F4DF91', '232 206 98', '#12110B', '#1B1A12', '#252319', '#F3F0E4', '#AAA58D', '#EEE7CC22', '#121006'),
    kovanye: palette('Кованые · красный', 'assets/races/icons/v1/kovanye.svg', '#E46F61', '#F0988D', '228 111 97', '#130D0C', '#1D1412', '#281B18', '#F4EAE7', '#AC9892', '#F0DAD522', '#150A08'),
    'classic-green': palette('B8 · прежний зелёный', '', '#B7F36B', '#D3FA9D', '183 243 107', '#0D100C', '#10170F', '#142014', '#EDF2E9', '#8D988A', '#EDF2E922', '#071008'),
  })

  return Object.freeze({
    version: 1,
    paletteAuto: Object.freeze({
      label: 'Автоматически',
      swatch: 'linear-gradient(135deg,#5DA9E9,#B7F36B)',
    }),
    palettes,
    spaceTokens: Object.freeze({
      '--space-bg': 'var(--bg)',
      '--space-haze-primary': 'color-mix(in srgb,var(--accent) 18%,var(--bg))',
      '--space-haze-secondary': 'color-mix(in srgb,var(--accent) 8%,var(--bg))',
      '--space-metal-light': 'color-mix(in srgb,var(--ink) 82%,var(--accent))',
      '--space-metal-mid': 'color-mix(in srgb,var(--muted) 78%,var(--accent))',
      '--space-metal-dark': 'color-mix(in srgb,var(--bg) 82%,var(--accent))',
      '--space-ship-hull': 'color-mix(in srgb,var(--panel-raised) 82%,var(--accent))',
      '--space-ship-shadow': 'color-mix(in srgb,var(--bg) 88%,var(--accent))',
      '--space-ship-glass': 'color-mix(in srgb,var(--muted) 72%,var(--accent))',
    }),
    defaults: Object.freeze({ socialDialogueHeight: 190 }),
    modes: Object.freeze({
      space: Object.freeze({ enterDurationMs: 240 }),
      city: Object.freeze({ dockGap: 5 }),
      bar: Object.freeze({}),
      government: Object.freeze({}),
    }),
    text: Object.freeze({
      common: Object.freeze({
        menu: 'Меню', settings: 'Настройки', general: 'Общие', graphics: 'Графика', audio: 'Звук',
      }),
      space: Object.freeze({
        sceneLabel: 'Космос, окрестности Земли',
        freeFlight: 'Свободный полёт',
        courseHint: 'ЛКМ по пространству или объекту — проложить курс.',
        bearing: 'КУРС 042 · СЕКТОР 07',
        takeoff: 'На орбиту ↑', land: 'К Земле ↓',
        endTurn: 'Завершить ход', skipTurn: 'Пропустить ход',
        earth: 'Земля', earthKind: 'Планета · Содружество',
        meridian: '«Меридиан»', meridianKind: 'Торговое судно',
        warden: 'Страж-7', wardenKind: 'Патрульный корвет',
      }),
    }),
    content: Object.freeze({
      spaceObjects: Object.freeze([
        Object.freeze({ id: 'earth', type: 'planet', labelKey: 'space.earth', kindKey: 'space.earthKind', distanceKm: 12400, position: Object.freeze({ x: 1115, y: 185 }), action: 'select-space-target', hull: 0, maxHull: 0 }),
        Object.freeze({ id: 'meridian', type: 'trader', labelKey: 'space.meridian', kindKey: 'space.meridianKind', distanceKm: 8240, position: Object.freeze({ x: 360, y: 235 }), action: 'select-space-target', hull: 64, maxHull: 80 }),
        Object.freeze({ id: 'warden', type: 'patrol', labelKey: 'space.warden', kindKey: 'space.wardenKind', distanceKm: 5780, position: Object.freeze({ x: 730, y: 155 }), action: 'select-space-target', hull: 82, maxHull: 100 }),
      ]),
    }),
  })
})
```

- [ ] **Step 4: Run test to verify it passes**

Run: `node --test prototypes/tests/b8-ui-config.test.cjs`

Expected: PASS, 2 tests, 0 failures.

- [ ] **Step 5: Commit**

```bash
git add prototypes/b8-ui-config.cjs prototypes/tests/b8-ui-config.test.cjs
git commit -m "Add declarative B8 UI configuration catalog"
```

---

### Task 2: Семантическая палитра реального космического SVG

**Files:**
- Modify: `ui-web/prototypes/b8-palette.cjs`
- Modify: `ui-web/prototypes/city-command-center-v8.html:7,328-355`
- Modify: `ui-web/prototypes/tests/b8-palette.test.cjs`
- Test: `ui-web/e2e/b8-space-theme.spec.ts`

**Interfaces:**
- Consumes: `B8UIConfig.palettes` и `B8UIConfig.spaceTokens` из Task 1.
- Produces: прежний `B8Palette` API; `B8Palette.PALETTES[id]` теперь дополнительно содержит все `--space-*`. Существующие `applyPalette(rootElement, input)` и `createPaletteStore(storage)` не меняют сигнатуры.

- [ ] **Step 1: Write failing unit and browser tests**

Добавить в `prototypes/tests/b8-palette.test.cjs`:

```js
const { PALETTES } = require('../b8-palette.cjs')

test('every effective palette exposes semantic space tokens', () => {
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--space-bg'], 'var(--bg)', id)
    assert.match(palette['--space-haze-primary'], /var\(--accent\)/, id)
    assert.match(palette['--space-metal-light'], /var\(--ink\)/, id)
  }
})

test('applyPalette installs space tokens on the root element', () => {
  const values = {}
  const root = { dataset: {}, style: { setProperty: (key, value) => { values[key] = value } } }
  applyPalette(root, { context: 'space', settings: { space: 'morn', planet: 'auto' }, playerRaceId: 'human' })
  assert.equal(root.dataset.palette, 'morn')
  assert.equal(values['--accent'], '#B7B7F2')
  assert.equal(values['--space-bg'], 'var(--bg)')
  assert.match(values['--space-ship-hull'], /var\(--panel-raised\)/)
})
```

Создать `e2e/b8-space-theme.spec.ts`:

```ts
import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const ids = ['human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green']

async function colors(page: Page) {
  return page.evaluate(() => {
    const at = (selector: string) => document.querySelector(selector)!
    return {
      background: getComputedStyle(at('.space-art > rect:first-of-type')).fill,
      haze: getComputedStyle(at('#space-haze stop:first-child')).stopColor,
      metal: getComputedStyle(at('#flight-metal stop:first-child')).stopColor,
      earth: getComputedStyle(at('#earth-ocean stop:first-child')).stopColor,
      star: getComputedStyle(at('#space-stars circle:first-child')).fill,
    }
  })
}

test('selected palette recolors real space SVG but preserves Earth and stars', async ({ page }) => {
  await page.goto(prototype)
  const samples = []
  for (const id of ids) {
    await page.evaluate(paletteId => {
      localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: paletteId, planet: 'auto' }))
    }, id)
    await page.reload()
    await page.locator('#context-action').click()
    await expect(page.locator('html')).toHaveAttribute('data-palette', id)
    samples.push(await colors(page))
    await page.screenshot({ path: `test-results/visual/b8-space-${id}.png`, fullPage: true, animations: 'disabled' })
  }
  expect(new Set(samples.map(sample => sample.background)).size).toBe(ids.length)
  expect(new Set(samples.map(sample => sample.haze)).size).toBe(ids.length)
  expect(new Set(samples.map(sample => sample.metal)).size).toBe(ids.length)
  expect(samples[3].haze).not.toBe('rgb(41, 64, 55)')
  for (const sample of samples) {
    expect(sample.earth).toBe(samples[0].earth)
    expect(sample.star).toBe(samples[0].star)
  }
})
```

- [ ] **Step 2: Run tests to verify the old defect**

Run: `node --test prototypes/tests/b8-palette.test.cjs`

Expected: FAIL: `PALETTES` не содержит `--space-*`.

Run: `npx playwright test e2e/b8-space-theme.spec.ts`

Expected: FAIL: все `background`, `haze` и `metal` остаются одинаковыми; у `morn` haze равен `rgb(41, 64, 55)`.

- [ ] **Step 3: Consume the catalog in b8-palette.cjs**

Заменить wrapper и удалить локальные функции `palette()`/`PALETTES`, оставив остальные функции модуля:

```js
(function (root, factory) {
  const dependency = typeof module === 'object' && module.exports
    ? require('./b8-ui-config.cjs')
    : root.B8UIConfig
  const api = factory(dependency)
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Palette = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function (config) {
  const AUTO = 'auto'
  const STORAGE_KEY = 'oncraft.b8.palette.v1'
  const PALETTES = Object.freeze(Object.fromEntries(
    Object.entries(config.palettes).map(([id, palette]) => [
      id,
      Object.freeze({ ...palette.tokens, ...config.spaceTokens }),
    ]),
  ))
```

В return оставить прежний API:

```js
return { PALETTES, DEFAULT_SETTINGS, STORAGE_KEY, normalizeSettings, resolvePaletteId, applyPalette, createPaletteStore }
```

В HTML перед `b8-palette.cjs` добавить каталог:

```html
<script src="b8-ui-config.cjs"></script>
<script src="b8-palette.cjs"></script>
```

- [ ] **Step 4: Replace tintable SVG literals with semantic tokens**

В `city-command-center-v8.html` использовать следующие точные замены, не меняя `earth-ocean`, `earth-night`, земные материки и `space-stars`:

```html
<radialGradient id="space-haze" cx="58%" cy="43%" r="68%"><stop offset="0" stop-color="var(--space-haze-primary)" stop-opacity=".42"/><stop offset=".48" stop-color="var(--space-haze-secondary)" stop-opacity=".22"/><stop offset="1" stop-color="var(--space-bg)" stop-opacity="0"/></radialGradient>
<linearGradient id="flight-metal" x1="0" y1="0" x2="1" y2="1"><stop stop-color="var(--space-metal-light)"/><stop offset=".45" stop-color="var(--space-metal-mid)"/><stop offset="1" stop-color="var(--space-metal-dark)"/></linearGradient>
<rect onclick="setSpaceCourse(null)" width="1400" height="700" fill="var(--space-bg)"/><rect onclick="setSpaceCourse(null)" width="1400" height="700" fill="url(#space-stars)"/><rect onclick="setSpaceCourse(null)" width="1400" height="700" fill="url(#space-haze)"/>
```

Для `meridian` заменить материалы:

```html
<rect x="-102" y="-48" width="204" height="154" fill="transparent"/><path d="M-54 0l30-13h57l34 13-34 13h-57z" fill="var(--space-ship-hull)" stroke="var(--space-metal-mid)" stroke-opacity=".55"/><path d="M-20-13L2-29l25 16M-20 13L2 29l25-16" fill="var(--space-ship-shadow)" stroke="var(--space-metal-mid)"/><rect x="-5" y="-5" width="35" height="10" fill="var(--space-ship-glass)" opacity=".55"/><path d="M-55 0h-45" stroke="var(--accent)" stroke-opacity=".3"/><circle class="ship-light" cx="45" cy="0" r="2.5" fill="#d0b979"/>
```

Для `warden`:

```html
<rect x="-78" y="-40" width="156" height="136" fill="transparent"/><path d="M-37 0l24-9h32l26 9-26 9h-32z" fill="var(--space-ship-hull)" stroke="var(--space-metal-light)" stroke-opacity=".55"/><path d="M-8-9L8-22l14 13M-8 9L8 22l14-13" fill="var(--space-ship-shadow)"/><circle class="ship-light" cx="25" cy="0" r="2" fill="#d0b979"/>
```

Для корабля игрока:

```html
<path d="M-62 0l38-20 55-9 56-36 30 5-19 40 53 20-53 20 19 40-30 5-56-36-55-9z" fill="url(#flight-metal)" stroke="var(--space-metal-light)" stroke-opacity=".6"/>
<path d="M-30-16L35 0-30 16 2 0z" fill="var(--space-ship-shadow)"/><path d="M45-25L75-48M45 25L75 48" stroke="var(--accent)" stroke-opacity=".4"/><ellipse cx="25" cy="0" rx="22" ry="7" fill="var(--space-ship-glass)" opacity=".48"/><circle cx="-52" cy="-10" r="3" fill="var(--accent)" filter="url(#space-glow)"/><circle cx="-52" cy="10" r="3" fill="var(--accent)" filter="url(#space-glow)"/>
```

- [ ] **Step 5: Run focused tests**

Run: `node --test prototypes/tests/b8-palette.test.cjs prototypes/tests/b8-ui-config.test.cjs`

Expected: PASS, 10 tests, 0 failures.

Run: `npx playwright test e2e/b8-space-theme.spec.ts e2e/b8-adaptive-palettes.spec.ts e2e/b8-palette-panels.spec.ts`

Expected: PASS, 0 failed; screenshots всех семи палитр созданы в `test-results/visual/`.

- [ ] **Step 6: Commit**

```bash
git add prototypes/b8-palette.cjs prototypes/city-command-center-v8.html prototypes/tests/b8-palette.test.cjs e2e/b8-space-theme.spec.ts
git commit -m "Apply semantic palettes to B8 space SVG"
```

---

### Task 3: Атомарные UI-overrides, хранение и JSON

**Files:**
- Create: `ui-web/prototypes/b8-ui-settings.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-settings.test.cjs`

**Interfaces:**
- Consumes: `B8UIConfig` и существующий `paletteStore.load()/save()` из Task 1–2.
- Produces: `B8UISettings.createSettings({config, paletteStore, storage, onChange})` → `{get, apply, reset, exportSettings, importSettings}`. `get()` возвращает `{version, config, overrides, paletteSettings}`; `exportSettings()` возвращает JSON string; `apply(patch)` принимает только `modes`, `text`, `content`, `paletteSettings`.

- [ ] **Step 1: Write failing tests**

Создать `prototypes/tests/b8-ui-settings.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { createPaletteStore } = require('../b8-palette.cjs')
const { createSettings, STORAGE_KEY } = require('../b8-ui-settings.cjs')

function memoryStorage() {
  const values = new Map()
  return {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
    value: key => values.get(key),
  }
}

function fixture(storage = memoryStorage()) {
  let palettes = { space: 'auto', planet: 'auto' }
  const paletteStore = createPaletteStore({
    getItem: () => JSON.stringify(palettes),
    setItem: (_, value) => { palettes = JSON.parse(value) },
  })
  let changes = 0
  const settings = createSettings({ config, paletteStore, storage, onChange: () => { changes += 1 } })
  return { settings, storage, paletteStore, changes: () => changes }
}

test('mode inherits defaults and partial apply preserves sibling settings', () => {
  const { settings } = fixture()
  settings.apply({ modes: { space: { enterDurationMs: 420 } }, text: { space: { courseHint: 'Новая подсказка' } } })
  const state = settings.get()
  assert.equal(state.config.modes.space.enterDurationMs, 420)
  assert.equal(state.config.modes.bar.socialDialogueHeight, 190)
  assert.equal(state.config.modes.government.socialDialogueHeight, 190)
  assert.equal(state.config.text.space.bearing, 'КУРС 042 · СЕКТОР 07')
  assert.equal(state.config.text.space.courseHint, 'Новая подсказка')
})

test('content arrays replace rather than merge', () => {
  const { settings } = fixture()
  const first = config.content.spaceObjects[0]
  settings.apply({ content: { spaceObjects: [first] } })
  assert.deepEqual(settings.get().config.content.spaceObjects, [first])
})

test('invalid nested values and prototype keys are rejected atomically', () => {
  const { settings } = fixture()
  settings.apply({ text: { space: { courseHint: 'До ошибки' } } })
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ modes: { unknown: { dockGap: 4 } } }), /unknown/)
  assert.throws(() => settings.apply({ text: { space: { courseHint: 42 } } }), /string/)
  assert.throws(() => settings.importSettings('{"version":1,"overrides":{"modes":{"space":{"enterDurationMs":500}},"__proto__":{"polluted":true}},"paletteSettings":{"space":"auto","planet":"auto"}}'))
  assert.equal(settings.exportSettings(), before)
  assert.equal({}.polluted, undefined)
})

test('export and import restore overrides and both palette choices', () => {
  const source = fixture()
  source.settings.apply({ paletteSettings: { space: 'morn', planet: 'ksi' }, text: { space: { bearing: 'ТЕСТ' } } })
  const json = source.settings.exportSettings()
  const target = fixture()
  target.settings.importSettings(json)
  assert.equal(target.settings.get().config.text.space.bearing, 'ТЕСТ')
  assert.deepEqual(target.settings.get().paletteSettings, { space: 'morn', planet: 'ksi' })
  assert.equal(JSON.parse(target.storage.value(STORAGE_KEY)).version, 1)
  target.settings.reset()
  assert.equal(target.settings.get().config.text.space.bearing, 'КУРС 042 · СЕКТОР 07')
  assert.deepEqual(target.settings.get().paletteSettings, { space: 'morn', planet: 'ksi' })
})

test('malformed and denied storage falls back without breaking settings', () => {
  const malformed = fixture({ getItem: () => '{bad', setItem: () => {} })
  assert.equal(malformed.settings.get().config.modes.space.enterDurationMs, 240)
  const denied = fixture({ getItem: () => { throw new Error('denied') }, setItem: () => { throw new Error('denied') } })
  assert.doesNotThrow(() => denied.settings.apply({ modes: { city: { dockGap: 8 } } }))
  assert.equal(denied.settings.get().config.modes.city.dockGap, 8)
})
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `node --test prototypes/tests/b8-ui-settings.test.cjs`

Expected: FAIL с `Cannot find module '../b8-ui-settings.cjs'`.

- [ ] **Step 3: Implement the settings module**

Создать `prototypes/b8-ui-settings.cjs` со следующим полным поведением. Все проверки выполняются до `onChange`; `mergeKnown` разрешает только ключи из каталога, рекурсивно объединяет plain objects и заменяет массивы.

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8UISettings = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const STORAGE_KEY = 'oncraft.b8.ui-overrides.v1'
  const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor'])
  const clone = value => value === undefined ? undefined : JSON.parse(JSON.stringify(value))
  const plain = value => value !== null && typeof value === 'object' && !Array.isArray(value)

  function assertSafe(value, path = 'settings') {
    if (!plain(value)) throw new Error(`${path} must be an object`)
    for (const key of Object.keys(value)) if (FORBIDDEN.has(key)) throw new Error(`${path}.${key} is forbidden`)
  }

  function mergeKnown(base, patch, path = 'overrides') {
    assertSafe(base, `${path}.base`)
    assertSafe(patch, path)
    const result = clone(base)
    for (const [key, value] of Object.entries(patch)) {
      if (FORBIDDEN.has(key) || !Object.hasOwn(base, key)) throw new Error(`${path}.${key} is unknown`)
      const previous = base[key]
      if (Array.isArray(previous)) {
        if (!Array.isArray(value)) throw new Error(`${path}.${key} must be an array`)
        result[key] = clone(value)
      } else if (plain(previous)) {
        result[key] = mergeKnown(previous, value, `${path}.${key}`)
      } else {
        if (typeof value !== typeof previous) throw new Error(`${path}.${key} must be ${typeof previous}`)
        if (typeof value === 'number' && !Number.isFinite(value)) throw new Error(`${path}.${key} must be finite`)
        if (typeof value === 'string' && value.length > 300) throw new Error(`${path}.${key} is too long`)
        result[key] = value
      }
    }
    return result
  }

  function textAt(text, path) {
    const [group, key] = String(path).split('.')
    return group && key && text[group] && typeof text[group][key] === 'string' ? text[group][key] : null
  }

  function validateObjects(objects, text) {
    if (!Array.isArray(objects) || objects.length === 0 || objects.length > 50) throw new Error('spaceObjects must contain 1..50 items')
    const ids = new Set()
    for (const object of objects) {
      assertSafe(object, 'spaceObject')
      const allowed = ['id', 'type', 'labelKey', 'kindKey', 'distanceKm', 'position', 'action', 'hull', 'maxHull']
      for (const key of Object.keys(object)) if (!allowed.includes(key)) throw new Error(`spaceObject.${key} is unknown`)
      if (!/^[a-z0-9-]+$/.test(object.id) || ids.has(object.id)) throw new Error(`invalid or duplicate id ${object.id}`)
      ids.add(object.id)
      if (!['planet', 'trader', 'patrol'].includes(object.type)) throw new Error(`unsupported type ${object.type}`)
      if (object.action !== 'select-space-target') throw new Error(`unsupported action ${object.action}`)
      if (!textAt(text, object.labelKey) || !textAt(text, object.kindKey)) throw new Error(`missing text for ${object.id}`)
      for (const key of ['distanceKm', 'hull', 'maxHull']) if (!Number.isFinite(object[key]) || object[key] < 0) throw new Error(`${object.id}.${key} must be non-negative`)
      if (object.type !== 'planet' && (object.maxHull <= 0 || object.hull > object.maxHull)) throw new Error(`${object.id} hull must fit 0..maxHull`)
      assertSafe(object.position, `${object.id}.position`)
      if (Object.keys(object.position).some(key => !['x', 'y'].includes(key)) || !Number.isFinite(object.position.x) || !Number.isFinite(object.position.y)) throw new Error(`${object.id}.position is invalid`)
    }
  }

  function validateRanges(config) {
    const ranges = [
      ['space', 'enterDurationMs', 0, 5000],
      ['city', 'dockGap', 0, 40],
      ['bar', 'socialDialogueHeight', 120, 400],
      ['government', 'socialDialogueHeight', 120, 400],
    ]
    for (const [mode, key, min, max] of ranges) {
      const value = config.modes[mode][key]
      if (!Number.isFinite(value) || value < min || value > max) throw new Error(`${mode}.${key} outside ${min}..${max}`)
    }
  }

  function effective(config, overrides) {
    const base = { modes: config.modes, text: config.text, content: config.content }
    const merged = mergeKnown(base, overrides)
    const modes = Object.fromEntries(Object.entries(merged.modes).map(([id, mode]) => [id, { ...clone(config.defaults), ...mode }]))
    const result = { ...clone(config), ...merged, modes }
    validateObjects(result.content.spaceObjects, result.text)
    validateRanges(result)
    return result
  }

  function defaultStorage() {
    try { return globalThis.localStorage || null } catch { return null }
  }

  function createSettings(input) {
    const { config, paletteStore, onChange = () => {} } = input
    const storage = Object.hasOwn(input, 'storage') ? input.storage : defaultStorage()
    function loadOverrides() {
      if (!storage) return {}
      try {
        const payload = JSON.parse(storage.getItem(STORAGE_KEY) || '{}')
        if (!plain(payload) || payload.version !== 1 || !plain(payload.overrides)) return {}
        effective(config, payload.overrides)
        return clone(payload.overrides)
      } catch { return {} }
    }
    let overrides = loadOverrides()

    function get() {
      return clone({ version: 1, config: effective(config, overrides), overrides, paletteSettings: paletteStore.load() })
    }

    function validatePalettes(value) {
      assertSafe(value, 'paletteSettings')
      if (Object.keys(value).some(key => !['space', 'planet'].includes(key))) throw new Error('unknown paletteSettings key')
      if (!['auto', ...Object.keys(config.palettes)].includes(value.space)) throw new Error(`unknown space palette ${value.space}`)
      if (!['auto', ...Object.keys(config.palettes)].includes(value.planet)) throw new Error(`unknown planet palette ${value.planet}`)
      return { space: value.space, planet: value.planet }
    }

    function commit(nextOverrides, nextPalettes) {
      const candidate = clone(nextOverrides)
      const palettes = validatePalettes(nextPalettes)
      effective(config, candidate)
      paletteStore.save(palettes)
      overrides = candidate
      if (storage) {
        try { storage.setItem(STORAGE_KEY, JSON.stringify({ version: 1, overrides })) } catch { /* UI remains usable. */ }
      }
      const state = get()
      onChange(state)
      return state
    }

    function apply(patch) {
      assertSafe(patch, 'patch')
      const { paletteSettings, ...uiPatch } = patch
      const merged = mergeKnown(overrides, uiPatch)
      return commit(merged, paletteSettings === undefined ? paletteStore.load() : paletteSettings)
    }

    function reset() { return commit({}, paletteStore.load()) }

    function exportSettings() {
      return JSON.stringify({ version: 1, overrides, paletteSettings: paletteStore.load() })
    }

    function importSettings(json) {
      const payload = typeof json === 'string' ? JSON.parse(json) : clone(json)
      assertSafe(payload, 'import')
      if (payload.version !== 1 || !plain(payload.overrides) || !plain(payload.paletteSettings)) throw new Error('invalid settings payload')
      return commit(payload.overrides, payload.paletteSettings)
    }

    return { get, apply, reset, exportSettings, importSettings }
  }

  return { STORAGE_KEY, createSettings }
})
```

- [ ] **Step 4: Run unit tests**

Run: `node --test prototypes/tests/b8-ui-settings.test.cjs prototypes/tests/b8-palette.test.cjs prototypes/tests/b8-ui-config.test.cjs`

Expected: PASS, 15 tests, 0 failures.

- [ ] **Step 5: Commit**

```bash
git add prototypes/b8-ui-settings.cjs prototypes/tests/b8-ui-settings.test.cjs
git commit -m "Add atomic B8 UI settings overrides"
```

---

### Task 4: Горячий `window.B8UI`, тексты и параметры режимов

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:7-20,86-96,325-365,482-484,804-847,1193`
- Test: `ui-web/e2e/b8-ui-settings.spec.ts`

**Interfaces:**
- Consumes: `B8UISettings.createSettings()` из Task 3 и `refreshB8Palette(context)` из существующего B8.
- Produces: `window.B8UI` с API Task 3; `b8UiConfig()` → effective config; `b8Text(path)` → string; `refreshB8UI()` обновляет токены, тексты и режим без закрытия `#popover`.

- [ ] **Step 1: Write failing browser tests**

Создать `e2e/b8-ui-settings.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('hot apply updates text and mode settings without closing settings or changing mode', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  const state = await page.evaluate(() => {
    const before = (window as any).eval('viewMode')
    const result = (window as any).B8UI.apply({
      text: { space: { courseHint: 'Новый порядок управления' } },
      modes: { space: { enterDurationMs: 420 }, city: { dockGap: 9 } },
    })
    return { before, after: (window as any).eval('viewMode'), inherited: result.config.modes.bar.socialDialogueHeight }
  })
  expect(state).toEqual({ before: 'space', after: 'space', inherited: 190 })
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('Новый порядок управления')
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'settings')
  await expect(page.locator('#popover')).toBeVisible()
  const tokens = await page.evaluate(() => ({
    duration: document.documentElement.style.getPropertyValue('--b8-space-enter-duration'),
    dock: document.documentElement.style.getPropertyValue('--b8-city-dock-gap'),
  }))
  expect(tokens).toEqual({ duration: '420ms', dock: '9px' })
})

test('JSON round trip persists and invalid import leaves the open scene unchanged', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  const exported = await page.evaluate(() => {
    ;(window as any).B8UI.apply({ text: { space: { courseHint: 'Переносимый текст' } }, paletteSettings: { space: 'morn', planet: 'ksi' } })
    return (window as any).B8UI.exportSettings()
  })
  await page.evaluate(() => (window as any).B8UI.reset())
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('ЛКМ по пространству или объекту — проложить курс.')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  const before = await page.evaluate(() => (window as any).B8UI.exportSettings())
  const error = await page.evaluate(() => {
    try {
      ;(window as any).B8UI.importSettings('{"version":1,"overrides":{"text":{"space":{"courseHint":"Не применить"}},"modes":{"broken":{}}},"paletteSettings":{"space":"auto","planet":"auto"}}')
      return ''
    } catch (error) { return String(error) }
  })
  expect(error).toContain('Error')
  expect(await page.evaluate(() => (window as any).B8UI.exportSettings())).toBe(before)
  await page.evaluate(json => (window as any).B8UI.importSettings(json), exported)
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('Переносимый текст')
  await page.reload()
  await page.locator('#context-action').click()
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('Переносимый текст')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
})
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `npx playwright test e2e/b8-ui-settings.spec.ts`

Expected: FAIL: `B8UI` и `[data-ui-text]` отсутствуют.

- [ ] **Step 3: Install the adapter in the HTML head**

Добавить `b8-ui-settings.cjs` после palette script. Заменить инициализацию следующим кодом; `refreshB8UI()` вызывается только в конце body, поэтому DOM существует:

```html
<script src="b8-ui-config.cjs"></script>
<script src="b8-palette.cjs"></script>
<script src="b8-ui-settings.cjs"></script>
<script>
window.b8PaletteStore = B8Palette.createPaletteStore()
window.b8PaletteState = {
  playerRaceId: 'human',
  planetRaceId: new URLSearchParams(location.search).get('race') === 'ksi' ? 'ksi' : 'human',
  settings: b8PaletteStore.load(),
}
window.refreshB8Palette = function (context) {
  const activeContext = context || (document.querySelector('.frame')?.classList.contains('space-active') ? 'space' : 'city')
  return B8Palette.applyPalette(document.documentElement, { context: activeContext, ...b8PaletteState })
}
window.b8UiSettings = B8UISettings.createSettings({
  config: B8UIConfig,
  paletteStore: b8PaletteStore,
  onChange: state => { b8PaletteState.settings = state.paletteSettings; refreshB8UI() },
})
window.b8UiConfig = () => b8UiSettings.get().config
window.b8Text = function (path) {
  const [group, key] = path.split('.')
  return b8UiConfig().text[group][key]
}
window.applyB8Texts = function () {
  document.querySelectorAll('[data-ui-text]').forEach(element => { element.textContent = b8Text(element.dataset.uiText) })
  document.querySelectorAll('[data-ui-aria-label]').forEach(element => { element.setAttribute('aria-label', b8Text(element.dataset.uiAriaLabel)) })
}
window.applyB8ModeTokens = function () {
  const modes = b8UiConfig().modes
  const style = document.documentElement.style
  style.setProperty('--b8-space-enter-duration', modes.space.enterDurationMs + 'ms')
  style.setProperty('--b8-city-dock-gap', modes.city.dockGap + 'px')
  style.setProperty('--b8-bar-dialogue-height', modes.bar.socialDialogueHeight + 'px')
  style.setProperty('--b8-government-dialogue-height', modes.government.socialDialogueHeight + 'px')
}
window.refreshB8UI = function () {
  refreshB8Palette(viewMode === 'space' ? 'space' : 'city')
  applyB8ModeTokens()
  if (typeof syncSpaceUi === 'function') syncSpaceUi()
  applyB8Texts()
  if (typeof renderSpaceObjects === 'function') renderSpaceObjects()
}
window.B8UI = b8UiSettings
refreshB8Palette('city')
</script>
```

`viewMode` объявлен позже через `let`; `refreshB8UI()` не вызывать в head. До инициализации в конце body `onChange` не срабатывает.

- [ ] **Step 4: Connect real text and mode consumers**

Использовать CSS variables в существующих правилах:

```css
.space-scene{animation:space-enter var(--b8-space-enter-duration,240ms) ease-out}
.city-dock{gap:var(--b8-city-dock-gap,5px)}
@media(min-width:701px){
  .bar-pos .social-dialogue{flex-basis:var(--b8-bar-dialogue-height,190px)}
  .archive-pos .social-dialogue{flex-basis:var(--b8-government-dialogue-height,190px)}
}
```

Добавить bindings без удаления существующих ID:

```html
<div id="space-scene" class="space-scene hidden" data-ui-aria-label="space.sceneLabel" aria-label="Космос, окрестности Земли">
<div class="space-bearing" data-ui-text="space.bearing">КУРС 042 · СЕКТОР 07</div>
<div class="space-mode"><div class="eyebrow" data-ui-text="space.freeFlight">Свободный полёт</div><strong id="space-flight-status">Корабль под вашим управлением</strong><p data-ui-text="space.courseHint">ЛКМ по пространству или объекту — проложить курс.</p><div id="space-autopilot" class="space-route hidden"></div></div>
```

В кнопке меню поставить `data-ui-text="common.menu"` на отдельный текстовый `span`. В `settingsPanel()` использовать и начальное значение, и binding, чтобы сохранённые overrides действовали при позднем открытии панели:

```html
<button class="settings-tab active" data-settings-tab="general" data-ui-text="common.general" onclick="switchSettingsTab('general')">${b8Text('common.general')}</button>
<button class="settings-tab" data-settings-tab="graphics" data-ui-text="common.graphics" onclick="switchSettingsTab('graphics')">${b8Text('common.graphics')}</button>
<button class="settings-tab" data-settings-tab="audio" data-ui-text="common.audio" onclick="switchSettingsTab('audio')">${b8Text('common.audio')}</button>
```

В `syncSpaceUi()` заменить литералы кнопок, сохранив `span` клавиш:

```js
function syncSpaceUi(){const context=document.getElementById('context-action'),turnButton=document.getElementById('turn-action');document.querySelectorAll('[data-space-only]').forEach(el=>el.classList.toggle('hidden',viewMode!=='space'));if(viewMode==='space'){context.textContent=b8Text('space.land');context.onclick=landOnEarth;turnButton.innerHTML=b8Text('space.endTurn')+' <span>Space</span>';}else{context.textContent=b8Text('space.takeoff');context.onclick=enterSpace;turnButton.innerHTML=b8Text('space.skipTurn')+' <span>+1</span>';}}
```

`enterSpace()` и `landOnEarth()` вызывают `syncSpaceUi()` после смены режима; добавить `applyB8Texts()` в конец `syncSpaceUi()` нельзя, потому что это перезапишет динамический `#space-flight-status` только при наличии binding — его binding не добавлять.

В `paletteSettingGroup()` удалить `paletteNames`/`paletteIcons` и читать каталог:

```js
function paletteSettingGroup(context) {
  const current = b8PaletteState.settings[context]
  const title = context === 'space' ? 'Палитра космоса' : 'Палитра планет'
  const hint = context === 'space' ? 'Авто — раса игрока' : 'Авто — раса текущей планеты'
  const ids = ['auto', ...Object.keys(B8UIConfig.palettes)]
  return `<section class="palette-setting" data-palette-group="${context}"><div class="palette-setting-head"><strong>${title}</strong><small>${hint}</small></div><div class="palette-options">${ids.map(id => {
    const active = current === id
    const metadata = id === 'auto' ? { label: B8UIConfig.paletteAuto.label, icon: '' } : B8UIConfig.palettes[id]
    const swatch = id === 'auto' ? B8UIConfig.paletteAuto.swatch : B8UIConfig.palettes[id].tokens['--accent']
    return `<button class="palette-choice ${active ? 'active' : ''}" data-palette-choice="${context}" data-palette-id="${id}" aria-pressed="${active}" onclick="changeB8Palette('${context}','${id}')"><span class="palette-swatch" style="background:${swatch}"></span>${metadata.icon ? `<img src="${metadata.icon}" alt="">` : '<span class="palette-auto-icon">◈</span>'}<span>${metadata.label}</span></button>`
  }).join('')}</div></section>`
}
```

В конец body перед `syncInventoryResource()` добавить:

```js
refreshB8UI();
syncInventoryResource();
```

- [ ] **Step 5: Run focused tests**

Run: `npx playwright test e2e/b8-ui-settings.spec.ts e2e/b8-adaptive-palettes.spec.ts e2e/b8-palette-panels.spec.ts e2e/b8-space-theme.spec.ts`

Expected: PASS, 0 failed. Открытая settings-панель не закрывается, reload сохраняет текст и палитры.

- [ ] **Step 6: Commit**

```bash
git add prototypes/city-command-center-v8.html e2e/b8-ui-settings.spec.ts
git commit -m "Add hot B8 UI configuration bindings"
```

---

### Task 5: Renderer каталога космических объектов

**Files:**
- Create: `ui-web/prototypes/b8-space-renderer.cjs`
- Modify: `ui-web/prototypes/city-command-center-v8.html:341-350,476-505`
- Test: `ui-web/prototypes/tests/b8-space-renderer.test.cjs`
- Test: `ui-web/e2e/b8-space-catalog.spec.ts`

**Interfaces:**
- Consumes: effective `content.spaceObjects` и `text` из Task 4.
- Produces: `B8SpaceRenderer.renderObject(object, text)` → SVG string; `renderSpaceObjects()` обновляет `spaceTargets`, `spaceHull`, `targetCoordinates` и `#space-objects`, сохраняя существующий `selectedSpaceTarget`, если ID остался в каталоге.

- [ ] **Step 1: Write failing renderer and browser tests**

Создать `prototypes/tests/b8-space-renderer.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { renderObject } = require('../b8-space-renderer.cjs')

test('renderer preserves stable ids, positions and semantic materials', () => {
  const object = config.content.spaceObjects[1]
  const svg = renderObject(object, config.text)
  assert.match(svg, /data-space-target="meridian"/)
  assert.match(svg, /transform="translate\(360 235\)"/)
  assert.match(svg, /id="target-weapons-meridian"/)
  assert.match(svg, /var\(--space-ship-hull\)/)
  assert.doesNotMatch(svg, /#344a3e|#3e5145|#1c2e26/)
})

test('renderer escapes configurable text', () => {
  const object = { ...config.content.spaceObjects[2], id: 'safe-id' }
  const text = { space: { warden: '<img src=x onerror=alert(1)>', wardenKind: 'A & B' } }
  const svg = renderObject(object, text)
  assert.match(svg, /&lt;IMG SRC=X ONERROR=ALERT\(1\)&gt;/)
  assert.match(svg, /A &amp; B/)
  assert.doesNotMatch(svg, /<IMG/)
})
```

Создать `e2e/b8-space-catalog.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('catalog keeps existing course, scan, weapons and landing behavior', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  await expect(page.locator('[data-space-target]')).toHaveCount(3)
  await page.locator('[data-space-target="meridian"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
  await page.locator('[data-utility="scanner"]').click()
  await expect(page.locator('#toast')).toContainText('трюм 46 / 80')
  await page.locator('[data-utility="weapons"]').click()
  await page.locator('[data-weapon="nose"]').click()
  await page.locator('[data-space-target="warden"]').click()
  await expect(page.locator('#target-weapons-warden')).toHaveText('1')
  await page.locator('#turn-action').click()
  await expect(page.locator('#toast')).toContainText('ИЛ → Страж-7')
  await page.locator('#context-action').click()
  await expect(page.locator('#city-scene')).toBeVisible()
})

test('a trader can be added and moved only through the content catalog', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  const result = await page.evaluate(() => {
    const objects = structuredClone((window as any).B8UI.get().config.content.spaceObjects)
    objects.push({ id: 'meridian-2', type: 'trader', labelKey: 'space.meridian', kindKey: 'space.meridianKind', distanceKm: 9000, position: { x: 470, y: 310 }, action: 'select-space-target', hull: 64, maxHull: 80 })
    ;(window as any).B8UI.apply({ content: { spaceObjects: objects } })
    return { mode: (window as any).eval('viewMode'), selected: (window as any).eval('selectedSpaceTarget') }
  })
  expect(result).toEqual({ mode: 'space', selected: 'meridian' })
  await expect(page.locator('[data-space-target]')).toHaveCount(4)
  await expect(page.locator('[data-space-target="meridian-2"]')).toHaveAttribute('transform', 'translate(470 310)')
  await page.locator('[data-space-target="meridian-2"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
})
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `node --test prototypes/tests/b8-space-renderer.test.cjs`

Expected: FAIL: модуль отсутствует.

Run: `npx playwright test e2e/b8-space-catalog.spec.ts`

Expected: FAIL: `#space-objects`, горячее добавление и четвёртый объект отсутствуют.

- [ ] **Step 3: Implement the isolated renderer**

Создать `prototypes/b8-space-renderer.cjs`:

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8SpaceRenderer = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const escapeHtml = value => String(value).replace(/[&<>"']/g, character => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[character])
  const distance = value => value.toLocaleString('ru-RU') + ' км'

  function shell(object, name, kind, content, metaX, metaY) {
    const id = escapeHtml(object.id)
    return `<g class="space-object" data-space-target="${id}" role="button" tabindex="0" aria-label="Выбрать ${escapeHtml(name)}" transform="translate(${object.position.x} ${object.position.y})" onclick="selectSpaceTarget('${id}')" onkeydown="if(event.key==='Enter'||event.key===' '){event.preventDefault();selectSpaceTarget('${id}')}">${content}<text class="object-meta" data-space-kind x="${metaX}" y="${metaY}">${escapeHtml(kind)} · ${distance(object.distanceKm)}</text></g>`
  }

  function renderPlanet(object, name, kind) {
    return shell(object, name, kind, `<path class="target-brackets" d="M-228-133v-22h24M204-155h24v22M228 155v22h-24M-204 177h-24v-22" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-115" y="240">${escapeHtml(name.toUpperCase())}</text>`, -115, 257)
  }

  function renderTrader(object, name, kind) {
    return shell(object, name, kind, `<rect x="-102" y="-48" width="204" height="154" fill="transparent"/><path d="M-54 0l30-13h57l34 13-34 13h-57z" fill="var(--space-ship-hull)" stroke="var(--space-metal-mid)" stroke-opacity=".55"/><path d="M-20-13L2-29l25 16M-20 13L2 29l25-16" fill="var(--space-ship-shadow)" stroke="var(--space-metal-mid)"/><rect x="-5" y="-5" width="35" height="10" fill="var(--space-ship-glass)" opacity=".55"/><path d="M-55 0h-45" stroke="var(--accent)" stroke-opacity=".3"/><circle class="ship-light" cx="45" cy="0" r="2.5" fill="#d0b979"/><path class="target-brackets" d="M-77-37h-14v14M77-37h14v14M91 37v14H77M-91 37v14h14" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-72" y="61">${escapeHtml(name.toUpperCase())}</text><text id="target-weapons-${escapeHtml(object.id)}" class="object-weapons" x="-72" y="94"></text>`, -72, 77)
  }

  function renderPatrol(object, name, kind) {
    return shell(object, name, kind, `<rect x="-78" y="-40" width="156" height="136" fill="transparent"/><path d="M-37 0l24-9h32l26 9-26 9h-32z" fill="var(--space-ship-hull)" stroke="var(--space-metal-light)" stroke-opacity=".55"/><path d="M-8-9L8-22l14 13M-8 9L8 22l14-13" fill="var(--space-ship-shadow)"/><circle class="ship-light" cx="25" cy="0" r="2" fill="#d0b979"/><path class="target-brackets" d="M-55-29h-11v11M55-29h11v11M66 29v11H55M-66 29v11h11" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-48" y="51">${escapeHtml(name.toUpperCase())}</text><text id="target-weapons-${escapeHtml(object.id)}" class="object-weapons" x="-48" y="83"></text>`, -48, 66)
  }

  function renderObject(object, text) {
    const [labelGroup, labelKey] = object.labelKey.split('.')
    const [kindGroup, kindKey] = object.kindKey.split('.')
    const name = text[labelGroup][labelKey]
    const kind = text[kindGroup][kindKey]
    if (object.type === 'planet') return renderPlanet(object, name, kind)
    if (object.type === 'trader') return renderTrader(object, name, kind)
    if (object.type === 'patrol') return renderPatrol(object, name, kind)
    throw new Error(`Unsupported space object type: ${object.type}`)
  }

  return { renderObject }
})
```

Renderer ставит прежние координаты подписей для каждого типа и не создаёт meta в координатах `0,0`.

Подключить в head:

```html
<script src="b8-space-renderer.cjs"></script>
```

- [ ] **Step 4: Replace static groups and derive runtime descriptors**

Заменить три существующие `.space-object` groups одним контейнером, оставив природную Землю и корабль игрока на прежних слоях:

```html
<g id="space-objects"></g>
```

Заменить статические `spaceTargets`, `spaceHull` и `targetCoordinates` следующим адаптером:

```js
let viewMode='city',selectedSpaceTarget='meridian',autopilotTarget=null;
let spaceTargets={},spaceHull={},targetCoordinates={};
function renderSpaceObjects(){
 const objects=b8UiConfig().content.spaceObjects;
 if(!objects.some(object=>object.id===selectedSpaceTarget))selectedSpaceTarget=objects[0].id;
 spaceTargets=Object.fromEntries(objects.map(object=>{
  const [labelGroup,labelKey]=object.labelKey.split('.'),[kindGroup,kindKey]=object.kindKey.split('.');
  return [object.id,{name:b8UiConfig().text[labelGroup][labelKey],kind:b8UiConfig().text[kindGroup][kindKey],distance:object.distanceKm.toLocaleString('ru-RU')+' км',distanceKm:object.distanceKm,type:object.type,maxHull:object.maxHull}];
 }));
 spaceHull=Object.fromEntries(objects.filter(object=>object.type!=='planet').map(object=>[object.id,spaceHull[object.id]===undefined?object.hull:Math.min(spaceHull[object.id],object.maxHull)]));
 targetCoordinates=Object.fromEntries(objects.filter(object=>object.type!=='planet').map(object=>[object.id,{x:object.position.x,y:object.position.y}]));
 const container=document.getElementById('space-objects');
 container.innerHTML=objects.map(object=>B8SpaceRenderer.renderObject(object,b8UiConfig().text)).join('');
 container.querySelectorAll('.space-object').forEach(object=>{object.addEventListener('mouseenter',()=>showSpaceObject(object.dataset.spaceTarget));object.addEventListener('mouseleave',hideSpaceObject);object.addEventListener('focus',()=>showSpaceObject(object.dataset.spaceTarget));object.addEventListener('blur',hideSpaceObject);});
 syncWeaponPanel();
}
```

Удалить прежнюю одноразовую регистрацию `document.querySelectorAll('.space-object')...`. Изменить consumers на числовую дальность и тип:

```js
function targetDistance(id){return spaceTargets[id].distanceKm;}
function updateSpaceHealth(){const hull=spaceHull[selectedSpaceTarget],max=spaceTargets[selectedSpaceTarget].maxHull;document.getElementById('space-target-health-fill').style.width=Math.max(0,hull/max*100)+'%';document.getElementById('space-target-health-value').textContent=Math.max(0,hull);}
```

В `showSpaceObject()` скрывать health для `target.type==='planet'`; в `assignSelectedWeapons()` запрещать наведение для `spaceTargets[targetId].type==='planet'`; в `talkToTarget()` возвращаться для планеты по тому же признаку. В `scanSpaceTarget()` оставить три прежних сообщения и добавить fallback:

```js
function scanSpaceTarget(){closeWeaponPanel();const target=spaceTargets[selectedSpaceTarget];const messages={earth:'Земля · класс M · население 8,1 млрд · посадка разрешена',meridian:'«Меридиан» · трюм 46 / 80 · корпус 64 / 80 · оружие не активно',warden:'Страж-7 · корпус 82 / 100 · два лазера · отношение: нейтральное'};showToast(messages[selectedSpaceTarget]||target.name+' · '+target.kind+' · '+target.distance);}
```

В `resolveWeaponFire()` перед выстрелом проверять `Number.isFinite(spaceHull[targetId])`, чтобы неизвестный демонстрационный объект не создавал `NaN`.

- [ ] **Step 5: Run focused tests**

Run: `node --test prototypes/tests/b8-space-renderer.test.cjs prototypes/tests/b8-ui-settings.test.cjs`

Expected: PASS, 7 tests, 0 failures.

Run: `npx playwright test e2e/b8-space-catalog.spec.ts e2e/b8-ui-settings.spec.ts e2e/b8-space-theme.spec.ts`

Expected: PASS, 0 failed. Новый trader добавлен без нового renderer и без изменения `viewMode`/текущей цели.

- [ ] **Step 6: Commit**

```bash
git add prototypes/b8-space-renderer.cjs prototypes/city-command-center-v8.html prototypes/tests/b8-space-renderer.test.cjs e2e/b8-space-catalog.spec.ts
git commit -m "Render B8 space objects from UI catalog"
```

---

### Task 6: Полная регрессия и визуальная приёмка

**Files:**
- Verify: все файлы Tasks 1–5
- Review: `ui-web/test-results/visual/b8-space-{human,ksi,morn,kovanye}.png`
- Review: свежие city/bar/government screenshots из существующих e2e

**Interfaces:**
- Consumes: весь реализованный `window.B8UI` API и существующий Playwright webServer.
- Produces: свежие результаты проверок и визуально подтверждённый B8; новых runtime API не добавлять.

- [ ] **Step 1: Run all prototype unit tests**

Run: `node --test prototypes/tests/*.test.cjs`

Expected: PASS, 0 failures. Зафиксировать фактическое число тестов по свежему выводу.

- [ ] **Step 2: Run the complete e2e suite**

Run: `npm run test:e2e`

Expected: PASS, 0 failed. Зафиксировать фактическое число тестов по свежему выводу; не использовать прежнее число 110 как ожидаемый результат.

- [ ] **Step 3: Inspect repository diff and generated screenshots**

Run из корня репозитория: `git diff --check && git status --short`

Expected: `git diff --check` без вывода; в status только запланированные файлы и незакоммиченные test artifacts, если они не ignored. Test artifacts не коммитить.

Перед просмотром проверить размер каждого PNG. Для изображений больше 3 MB создать уменьшенную копию в workspace и просматривать её. Просмотреть минимум `human`, `ksi`, `morn`, `kovanye` в космосе при 1440 px, затем город/бар/правительство при 1440 и 1280 px.

Checklist:
- у `morn` лавандовые фон/металл, у `kovanye` красно-медные, у `ksi` зелёные;
- Земля и звёзды визуально одинаковы между палитрами;
- HUD читается, нет зелёного остаточного оттенка у незелёных тем;
- панели не перекрывают действия, нет горизонтального overflow;
- город, бар и правительство не изменились, кроме явно заданных config values.

- [ ] **Step 4: Verify hot editing manually in one browser session**

Через Playwright `page.evaluate()` выполнить и проверить без reload:

```js
B8UI.apply({ text: { space: { courseHint: 'ПКМ — настройки · ЛКМ — курс' } }, modes: { city: { dockGap: 8 }, space: { enterDurationMs: 300 } } })
const exported = B8UI.exportSettings()
B8UI.reset()
B8UI.importSettings(exported)
```

Expected: подсказка и CSS variables меняются, reset восстанавливает defaults, import возвращает текст и 300 ms; текущий режим и открытая панель остаются на месте. После проверки закрыть browser context; отдельный dev server не запускать.

- [ ] **Step 5: Final commit for verification fixes only**

Если визуальная приёмка выявила дефект, исправить его через Tasks 2–5, повторить узкий и полный тесты, затем:

```bash
git add prototypes e2e
git commit -m "Refine B8 UI configuration after visual review"
```

Если исправлений нет, не создавать пустой commit. Финальный `git status --short` должен быть чистым; `git log -5 --oneline` должен показывать фактические commits Tasks 1–5.

## Self-Review Checklist

- Spec §2 и §6: старый дефект воспроизводится Task 2 Step 2 через computed SVG colors, а не через `data-palette`.
- Spec §3.1: каталог, palette metadata и auto-swatch централизованы Tasks 1, 2 и 4.
- Spec §3.2: tintable материалы переведены на `--space-*`; Earth/stars явно сравниваются Task 2.
- Spec §3.3: defaults + mode overrides и реальные text/CSS consumers подключены Task 4; лор не переносится.
- Spec §3.4: все три объекта переведены в каталог, добавление trader одной записью проверяется Task 5.
- Spec §4: `get/apply/reset/exportSettings/importSettings`, recursion, array replacement, atomic validation и version 1 реализованы Tasks 3–4.
- Spec §5: нет новых игровых подсистем, live UI, B9, миграций save или неиспользуемых полей.
- Имена согласованы во всех задачах: `B8UIConfig`, `B8UISettings`, `B8SpaceRenderer`, `b8UiConfig()`, `b8Text()`, `refreshB8UI()`, `renderSpaceObjects()`.
- `exportSettings()` везде возвращает string; `importSettings()` принимает string или object; `reset()` не сбрасывает палитры.
