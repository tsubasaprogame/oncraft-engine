# B8 Adaptive Palettes Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить в B8 независимые сохраняемые палитры космоса и планет, синюю земную тему, правительство человеческих Домов и бар с отдельными NPC-спрайтами.

**Architecture:** Чистый модуль `b8-palette.cjs` решает, какая палитра активна, и применяет семантические CSS custom properties. B8 хранит только демонстрационные `playerRaceId`, `planetRaceId` и настройки представления; социальные сцены используют чистые фоны и отдельные спрайты, а внутренний `archive` остаётся алиасом `government`.

**Tech Stack:** HTML, CSS, browser JavaScript, Node.js `node:test`, Playwright, локальные PNG/WebP-ресурсы.

## Global Constraints

- Основной и единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; параллельные макеты не создавать.
- Живые клиенты, игровые правила, Save Format v1 и Render API v1 не меняются.
- Космос по умолчанию использует расу игрока; планета по умолчанию использует расу планеты; две фиксации независимы.
- В B8 настройки хранятся только в `localStorage`, без детерминированного RNG и save/replay.
- Старые изображения и ресурсы V1/V2/V3 не удалять.
- Новые фоны не содержат текст, HUD, логотипы или запечённых NPC.
- Ошибки, предупреждения, враждебность и естественные цвета звёзд не перекрашивать акцентом.
- Не оставлять запущенный dev-server после проверок.

## File Structure

- Create `ui-web/prototypes/b8-palette.cjs`: каталог палитр, нормализация настроек, storage adapter, выбор и применение темы.
- Create `ui-web/prototypes/tests/b8-palette.test.cjs`: чистые unit-тесты без DOM и браузера.
- Modify `ui-web/prototypes/city-command-center-v8.html`: CSS-токены, настройки, переходы, социальные сцены и видимые тексты.
- Create `ui-web/e2e/b8-adaptive-palettes.spec.ts`: браузерные проверки сохранения, переходов, правительства и бара.
- Create `ui-web/prototypes/assets/procedural/venues/human/government/earth-capital-v1.png`: чистый высотный кабинет.
- Create `ui-web/prototypes/assets/procedural/npc/human/iria-veres.png`: прозрачный спрайт Ирии Верес.
- Create `ui-web/prototypes/assets/procedural/npc/human/mark-sollen.png`: прозрачный спрайт Марка Соллена.
- Create `ui-web/prototypes/assets/procedural/venues/human/bar/earth-capital-v1.png`: чистый синий бар без людей.
- Create `ui-web/prototypes/assets/procedural/npc/human/barkeeper.png`: прозрачный спрайт бармена.
- Create `ui-web/prototypes/assets/procedural/npc/ksi/tirk.png`: прозрачный спрайт Тирка.
- Create `ui-web/prototypes/assets/procedural/npc/reglane/dors.png`: прозрачный спрайт Дорса.

---

### Task 1: Движок палитр

**Files:**
- Create: `ui-web/prototypes/b8-palette.cjs`
- Test: `ui-web/prototypes/tests/b8-palette.test.cjs`

**Interfaces:**
- Consumes: ничего внешнего; browser global или Node `require`.
- Produces: `PALETTES`, `DEFAULT_SETTINGS`, `normalizeSettings(value)`, `resolvePaletteId(input)`, `applyPalette(root, input)`, `createPaletteStore(storage?)`.

- [ ] **Step 1: Написать падающие unit-тесты**

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const {
  DEFAULT_SETTINGS,
  normalizeSettings,
  resolvePaletteId,
  applyPalette,
  createPaletteStore,
} = require('../b8-palette.cjs')

test('defaults keep space and planet automatic and independent', () => {
  assert.deepEqual(DEFAULT_SETTINGS, { space: 'auto', planet: 'auto' })
  assert.equal(resolvePaletteId({ context: 'space', settings: DEFAULT_SETTINGS, playerRaceId: 'morn' }), 'morn')
  assert.equal(resolvePaletteId({ context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'human' }), 'human')
})

test('fixed space and planet palettes do not affect each other', () => {
  const settings = { space: 'ksi', planet: 'classic-green' }
  assert.equal(resolvePaletteId({ context: 'space', settings, playerRaceId: 'human' }), 'ksi')
  assert.equal(resolvePaletteId({ context: 'city', settings, planetRaceId: 'human' }), 'classic-green')
})

test('invalid races and settings fall back safely', () => {
  assert.deepEqual(normalizeSettings({ space: 'broken', planet: 42 }), DEFAULT_SETTINGS)
  assert.equal(resolvePaletteId({ context: 'space', settings: DEFAULT_SETTINGS, playerRaceId: 'unknown' }), 'human')
  assert.equal(resolvePaletteId({ context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'unknown' }), 'human')
})

test('store survives malformed JSON and denied storage', () => {
  const malformed = createPaletteStore({ getItem: () => '{bad', setItem: () => {} })
  assert.deepEqual(malformed.load(), DEFAULT_SETTINGS)
  const denied = createPaletteStore({
    getItem: () => { throw new Error('denied') },
    setItem: () => { throw new Error('denied') },
  })
  assert.deepEqual(denied.load(), DEFAULT_SETTINGS)
  assert.deepEqual(denied.save({ space: 'ksi', planet: 'auto' }), { space: 'ksi', planet: 'auto' })
})

test('store normalizes persisted values', () => {
  let value = JSON.stringify({ space: 'tikhie', planet: 'kovanye' })
  const store = createPaletteStore({ getItem: () => value, setItem: (_, next) => { value = next } })
  assert.deepEqual(store.load(), { space: 'tikhie', planet: 'kovanye' })
  store.save({ space: 'invalid', planet: 'reglane' })
  assert.deepEqual(store.load(), { space: 'auto', planet: 'reglane' })
})

test('applyPalette sets data attribute and semantic tokens', () => {
  const values = {}
  const root = { dataset: {}, style: { setProperty: (key, value) => { values[key] = value } } }
  const id = applyPalette(root, { context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'human' })
  assert.equal(id, 'human')
  assert.equal(root.dataset.palette, 'human')
  assert.equal(values['--accent'], '#5DA9E9')
  assert.equal(values['--accent-rgb'], '93 169 233')
  assert.equal(values['--danger'], '#E87878')
})
```

- [ ] **Step 2: Запустить тесты и убедиться в ожидаемом сбое**

Run from repository root:

```bash
node --test ui-web/prototypes/tests/b8-palette.test.cjs
```

Expected: FAIL with `Cannot find module '../b8-palette.cjs'`.

- [ ] **Step 3: Реализовать модуль палитр**

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Palette = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const AUTO = 'auto'
  const STORAGE_KEY = 'oncraft.b8.palette.v1'

  function palette(accent, strong, rgb, bg, panel, raised, ink, muted, line, shade) {
    return Object.freeze({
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
    })
  }

  const PALETTES = Object.freeze({
    human: palette('#5DA9E9', '#8CC7F5', '93 169 233', '#0B1118', '#101923', '#142231', '#EAF2F8', '#8C9CAE', '#D5E8F522', '#07101B'),
    reglane: palette('#E69B63', '#F2BC91', '230 155 99', '#120F0C', '#1B1612', '#251D17', '#F3ECE6', '#A99A8E', '#F1DFCF22', '#120C08'),
    ksi: palette('#82D46E', '#ACE69E', '130 212 110', '#0C110C', '#121A13', '#19241A', '#EDF3EA', '#93A48F', '#DDEDDA22', '#081109'),
    morn: palette('#B7B7F2', '#D5D5FA', '183 183 242', '#100F17', '#181722', '#211F2E', '#F0EFF8', '#A19FB5', '#E4E3F522', '#0D0B17'),
    tikhie: palette('#E8CE62', '#F4DF91', '232 206 98', '#12110B', '#1B1A12', '#252319', '#F3F0E4', '#AAA58D', '#EEE7CC22', '#121006'),
    kovanye: palette('#E46F61', '#F0988D', '228 111 97', '#130D0C', '#1D1412', '#281B18', '#F4EAE7', '#AC9892', '#F0DAD522', '#150A08'),
    'classic-green': palette('#B7F36B', '#D3FA9D', '183 243 107', '#0D100C', '#10170F', '#142014', '#EDF2E9', '#8D988A', '#EDF2E922', '#071008'),
  })

  const DEFAULT_SETTINGS = Object.freeze({ space: AUTO, planet: AUTO })

  function normalizeChoice(value) {
    return value === AUTO || Object.hasOwn(PALETTES, value) ? value : AUTO
  }

  function normalizeSettings(value) {
    return {
      space: normalizeChoice(value && value.space),
      planet: normalizeChoice(value && value.planet),
    }
  }

  function resolvePaletteId(input) {
    const context = input.context === 'space' ? 'space' : 'city'
    const settings = normalizeSettings(input.settings)
    const settingKey = context === 'space' ? 'space' : 'planet'
    if (settings[settingKey] !== AUTO) return settings[settingKey]
    const raceId = context === 'space' ? input.playerRaceId : input.planetRaceId
    return Object.hasOwn(PALETTES, raceId) ? raceId : 'human'
  }

  function applyPalette(rootElement, input) {
    const id = resolvePaletteId(input)
    rootElement.dataset.palette = id
    for (const [name, value] of Object.entries(PALETTES[id])) rootElement.style.setProperty(name, value)
    return id
  }

  function defaultStorage() {
    try { return globalThis.localStorage || null } catch { return null }
  }

  function createPaletteStore(storage) {
    const target = arguments.length ? storage : defaultStorage()
    return {
      load() {
        if (!target) return { ...DEFAULT_SETTINGS }
        try { return normalizeSettings(JSON.parse(target.getItem(STORAGE_KEY) || '{}')) }
        catch { return { ...DEFAULT_SETTINGS } }
      },
      save(value) {
        const normalized = normalizeSettings(value)
        if (target) {
          try { target.setItem(STORAGE_KEY, JSON.stringify(normalized)) } catch { /* UI remains usable without persistence. */ }
        }
        return normalized
      },
    }
  }

  return { PALETTES, DEFAULT_SETTINGS, STORAGE_KEY, normalizeSettings, resolvePaletteId, applyPalette, createPaletteStore }
})
```

- [ ] **Step 4: Запустить unit-тесты**

```bash
node --test ui-web/prototypes/tests/b8-palette.test.cjs
```

Expected: 6 tests PASS, 0 FAIL.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-palette.cjs ui-web/prototypes/tests/b8-palette.test.cjs
git commit -m "Add B8 adaptive palette engine"
```

---

### Task 2: Подключение палитр, настройки и переходы B8

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html`
- Test: `ui-web/e2e/b8-adaptive-palettes.spec.ts`

**Interfaces:**
- Consumes: `window.B8Palette` и API из Task 1.
- Produces: `window.b8PaletteState`, `window.refreshB8Palette(context?)`, `window.changeB8Palette(context, paletteId)`, `paletteSettingGroup(context)`.

- [ ] **Step 1: Написать падающий браузерный тест**

```ts
import { expect, test, type Page } from '@playwright/test'

async function openSettings(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
}

async function choosePalette(page: Page, context: 'space' | 'planet', id: string) {
  await page.locator(`[data-palette-choice="${context}"][data-palette-id="${id}"]`).click()
}

test('space and planet palettes persist independently across transitions and reload', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')

  await openSettings(page)
  await choosePalette(page, 'planet', 'classic-green')
  await choosePalette(page, 'space', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.locator('#popover .close').click()

  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')

  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')

  await openSettings(page)
  await choosePalette(page, 'space', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
  await page.locator('#popover .close').click()
  await page.locator('#context-action').click()
  await openSettings(page)
  await choosePalette(page, 'planet', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
})
```

Run from `ui-web`:

```bash
npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts
```

Expected: FAIL because `data-palette` and palette controls do not exist.

- [ ] **Step 2: Применить начальную тему до отрисовки и обновлять её при переходах**

Перед первым `<style>` подключить модуль и инициализацию:

```html
<script src="b8-palette.cjs"></script>
<script>
window.b8PaletteStore = B8Palette.createPaletteStore()
window.b8PaletteState = {
  playerRaceId: 'human',
  planetRaceId: 'human',
  settings: b8PaletteStore.load(),
}
window.refreshB8Palette = function (context) {
  const activeContext = context || (document.querySelector('.frame')?.classList.contains('space-active') ? 'space' : 'city')
  return B8Palette.applyPalette(document.documentElement, { context: activeContext, ...b8PaletteState })
}
refreshB8Palette('city')
</script>
```

В `enterSpace()` после `viewMode='space'` вызвать `refreshB8Palette('space')`; в `landOnEarth()` после `viewMode='city'` вызвать `refreshB8Palette('city')`.

Добавить семантические CSS-правила:

```css
body{background:var(--bg);color:var(--ink)}
.frame{background:var(--bg)}
.popover{background:var(--panel);border-color:var(--line)}
.pop-head,.pop-footer,.social-dialogue{background:var(--panel-raised);border-color:rgb(var(--accent-rgb)/.25)}
.city-shade{background:linear-gradient(180deg,rgb(var(--accent-rgb)/.04),transparent 45%,var(--scene-shade))}
.city-connector-path{stroke:var(--accent);filter:drop-shadow(0 0 5px rgb(var(--accent-rgb)/.5))}
.star-node:hover,.star-node.selected{border-color:var(--accent)}
#galaxy-route-line{stroke:var(--accent)}
```

Механически заменить старый акцент во всём B8, не трогая каталог `classic-green` в отдельном модуле:

```bash
python - <<'PY'
from pathlib import Path
import re
path = Path('ui-web/prototypes/city-command-center-v8.html')
text = path.read_text(encoding='utf-8')

def replace(match):
    alpha = match.group(1)
    if not alpha:
        return 'var(--accent)'
    opacity = round(int(alpha, 16) / 255, 3)
    return f'rgb(var(--accent-rgb)/{opacity})'

text = re.sub(r'#b7f36b([0-9a-fA-F]{2})?\b', replace, text, flags=re.IGNORECASE)
path.write_text(text, encoding='utf-8')
PY
```

После замены `#e1ffc0` в `galaxy-route-nodes` заменить на `var(--accent-strong)`. Не заменять цвета звёзд и статусов.

- [ ] **Step 3: Добавить две группы выбора в настройки**

```js
const paletteNames = {
  auto: 'Автоматически',
  human: 'Люди · синий',
  reglane: 'Регланы · медь',
  ksi: 'Кси · зелёный',
  morn: 'Морн · лаванда',
  tikhie: 'Тихие · жёлтый',
  kovanye: 'Кованые · красный',
  'classic-green': 'B8 · прежний зелёный',
}
const paletteIcons = {
  human: 'assets/races/icons/v1/human.svg',
  reglane: 'assets/races/icons/v1/reglane.svg',
  ksi: 'assets/races/icons/v1/ksi.svg',
  morn: 'assets/races/icons/v1/morn.svg',
  tikhie: 'assets/races/icons/v1/tikhie.svg',
  kovanye: 'assets/races/icons/v1/kovanye.svg',
}
function paletteSettingGroup(context) {
  const current = b8PaletteState.settings[context]
  const title = context === 'space' ? 'Палитра космоса' : 'Палитра планет'
  const hint = context === 'space' ? 'Авто — раса игрока' : 'Авто — раса текущей планеты'
  const ids = ['auto', ...Object.keys(B8Palette.PALETTES)]
  return `<section class="palette-setting" data-palette-group="${context}"><div class="palette-setting-head"><strong>${title}</strong><small>${hint}</small></div><div class="palette-options">${ids.map(id => {
    const active = current === id
    const icon = paletteIcons[id]
    const swatch = id === 'auto' ? 'linear-gradient(135deg,#5DA9E9,#B7F36B)' : B8Palette.PALETTES[id]['--accent']
    return `<button class="palette-choice ${active ? 'active' : ''}" data-palette-choice="${context}" data-palette-id="${id}" aria-pressed="${active}" onclick="changeB8Palette('${context}','${id}')"><span class="palette-swatch" style="background:${swatch}"></span>${icon ? `<img src="${icon}" alt="">` : '<span class="palette-auto-icon">◈</span>'}<span>${paletteNames[id]}</span></button>`
  }).join('')}</div></section>`
}
function changeB8Palette(context, paletteId) {
  if (!['space', 'planet'].includes(context)) return
  b8PaletteState.settings = b8PaletteStore.save({ ...b8PaletteState.settings, [context]: paletteId })
  refreshB8Palette(viewMode === 'space' ? 'space' : 'city')
  document.querySelectorAll(`[data-palette-choice="${context}"]`).forEach(button => {
    const active = button.dataset.paletteId === b8PaletteState.settings[context]
    button.classList.toggle('active', active)
    button.setAttribute('aria-pressed', String(active))
  })
}
```

В `settingsPanel()` внутри `settings-general` после вводного абзаца вставить:

```js
${paletteSettingGroup('space')}${paletteSettingGroup('planet')}
```

Добавить CSS:

```css
.palette-setting{margin:0 0 18px;padding-bottom:16px;border-bottom:1px solid var(--line)}
.palette-setting-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px;margin-bottom:10px}
.palette-setting-head strong{font-size:12px;font-weight:500}.palette-setting-head small{color:var(--muted);font-size:9px}
.palette-options{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:6px}
.palette-choice{display:grid;grid-template-columns:12px 20px 1fr;gap:8px;align-items:center;padding:8px;border:1px solid var(--line);background:transparent;color:var(--muted);cursor:pointer;text-align:left;font-size:9px}
.palette-choice:hover,.palette-choice.active{border-color:var(--accent);color:var(--ink);background:rgb(var(--accent-rgb)/.07)}
.palette-choice img,.palette-auto-icon{width:18px;height:18px;object-fit:contain}.palette-swatch{width:10px;height:10px;border-radius:50%}
```

Обновить `settings.eyebrow` на `Интерфейс · выбор палитры сохраняется`, а footer — на `Космос и планеты настраиваются независимо`.

- [ ] **Step 4: Запустить проверки**

```bash
node --test ui-web/prototypes/tests/b8-palette.test.cjs
cd ui-web && npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts
```

Expected: unit 6 PASS; Playwright 1 PASS.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-adaptive-palettes.spec.ts
git commit -m "Add persistent B8 palette controls"
```

---

### Task 3: Правительство человеческих Домов

**Files:**
- Create: три ресурса правительства из File Structure
- Modify: `ui-web/prototypes/city-command-center-v8.html`
- Test: `ui-web/e2e/b8-adaptive-palettes.spec.ts`

**Interfaces:**
- Consumes: `socialScenes`, `socialScenePanel()`, `socialState`, `deliverArchivePackage()` и текущий `quiet-channel`.
- Produces: необязательное поле `npc.sprite`, два человеческих NPC, видимое название `Правительство`; ID `archive` и `deliver-package` сохраняются.

- [ ] **Step 1: Добавить падающий тест правительства и завершения задания**

```ts
test('Earth government uses human House representatives and completes the existing quest', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  await page.locator('[data-building="archive"]').click()
  await expect(page.getByRole('heading', { name: 'Правительство', exact: true })).toBeVisible()
  await expect(page.getByText('Ирия Верес', { exact: true })).toBeVisible()
  await expect(page.getByText('Марк Соллен', { exact: true })).toBeVisible()
  await expect(page.getByText('Кел-Ан', { exact: true })).toHaveCount(0)
  await expect(page.locator('.social-art')).toHaveJSProperty('complete', true)
  await expect(page.locator('.social-npc-sprite')).toHaveCount(2)
  await page.getByRole('button', { name: 'Передать пакет →' }).click()
  await expect(page.getByText('Пакет данных передан · задание «Тихий канал» завершено')).toBeVisible()
  await expect(page.locator('#resource-inventory')).toHaveText('19 / 96')
  await page.locator('[data-utility="inventory"]').click()
  await expect(page.locator('[data-storage-location="ship"][data-storage-index="1"] .item-count')).toHaveText('1')
})
```

Run from `ui-web`:

```bash
npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts -g "Earth government"
```

Expected: FAIL because the heading and human representatives are absent.

- [ ] **Step 2: Сгенерировать чистый фон и два прозрачных спрайта**

Использовать `image_generation`. Фон: 1536 × 1024 или ближайший доступный горизонтальный размер, без текста и людей:

```text
Spacious futuristic human government negotiation office on the upper floor of a skyscraper, very high ceiling, panoramic floor-to-ceiling windows overlooking a dense elegant sci-fi capital, long dark conference table with empty chairs, restrained graphite materials, subtle cobalt blue light strips, atmospheric daylight, prestigious but not imperial, clear empty floor areas for two standing characters at left 20 percent and right 72 percent, cinematic realistic game environment, wide composition, no people, no text, no logos, no interface.
```

Ирия: прозрачный full-body PNG, взрослая человеческая женщина, одежда Дома Верес с синими акцентами, спокойная уверенная поза, реалистичный стиль V3, без текста. Марк: прозрачный full-body PNG, взрослый человек, другой силуэт и одежда Дома Соллен с тёмно-синими акцентами, без текста. Использовать `characters/v3/human.png` только как расовый референс, не копировать один портрет на оба NPC.

Проверить естественные размеры, прозрачность и отсутствие лишних надписей через просмотр изображений.

- [ ] **Step 3: Поддержать отдельные NPC-спрайты в renderer**

Добавить CSS:

```css
.social-npc-sprite{position:absolute;z-index:1;object-fit:contain;object-position:center bottom;pointer-events:none;user-select:none}
.social-hotspot{z-index:2}
.social-stage-shade{z-index:0}
```

В `socialScenePanel()` между shade и hotspot-кнопками вставить:

```js
${scene.npcs.filter(item => item.sprite).map(item => `<img class="social-npc-sprite" src="${item.sprite}" alt="" draggable="false" style="left:${item.x}%;top:${item.y}%;width:${item.w}%;height:${item.h}%">`).join('')}
```

- [ ] **Step 4: Заменить земную сцену и синхронизировать видимые тексты**

```js
archive: {
  image: 'assets/procedural/venues/human/government/earth-capital-v1.png',
  alt: 'Правительство Земли · кабинет Домов в высотке',
  npcs: [
    { id: 'iria-veres', name: 'Ирия Верес', role: 'Дом Верес · хранительница слова', glyph: 'И', sprite: 'assets/procedural/npc/human/iria-veres.png', quote: '«Дом выслушает. Но помни: обещание становится общим для всех, кто за тебя отвечает»', x: 16, y: 22, w: 20, h: 68, actions: [{ id: 'deliver-package', label: 'Передать пакет →' }] },
    { id: 'mark-sollen', name: 'Марк Соллен', role: 'Дом Соллен · переговорщик', glyph: 'М', sprite: 'assets/procedural/npc/human/mark-sollen.png', quote: '«Новая сделка возможна, если обе стороны согласны. Односторонний отказ — уже нарушение»', x: 67, y: 23, w: 20, h: 68, actions: [{ id: 'word', label: 'Спросить о слове Дома', reply: '«Слово не цепь. Это цена, по которой с тобой соглашаются иметь дело»' }] },
  ],
}
```

Установить `socialState.archive.selected = 'iria-veres'`. В `configs.archive` использовать `title: 'Правительство'`, `eyebrow: 'Дома Земли · слово и репутация'`.

Заменить видимые «Главный Архив» на «Правительство», «начальница Кел-Ан» на «Ирия Верес», «Кел-Ан» на «Ирия Верес» только в земных данных, журнале, новостях, поиске, описании пакета, рейтинге и aria-label. Не переименовывать внутренние `archive`, `quiet-channel`, `deliverArchivePackage`, `deliver-package`; не менять Дорса в баре.

- [ ] **Step 5: Запустить проверки**

```bash
cd ui-web && npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts
```

Expected: 2 PASS, 0 FAIL; изображения загружены, задание завершается один раз и без дубликатов.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-adaptive-palettes.spec.ts ui-web/prototypes/assets/procedural/venues/human/government ui-web/prototypes/assets/procedural/npc/human/iria-veres.png ui-web/prototypes/assets/procedural/npc/human/mark-sollen.png
git commit -m "Rebuild Earth government around human Houses"
```

---

### Task 4: Синий бар с заменяемыми NPC и финальная приёмка

**Files:**
- Create: четыре ресурса бара и NPC из File Structure
- Modify: `ui-web/prototypes/city-command-center-v8.html`
- Test: `ui-web/e2e/b8-adaptive-palettes.spec.ts`

**Interfaces:**
- Consumes: `npc.sprite` и renderer из Task 3.
- Produces: земной `bar` на чистом фоне с тремя заменяемыми NPC; прежние ID, диалоги и действия сохранены.

- [ ] **Step 1: Добавить падающий браузерный тест бара и двух размеров**

```ts
test('Earth bar keeps three interactive NPCs inside the panel at 1440 and 1280', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  for (const width of [1440, 1280]) {
    await page.setViewportSize({ width, height: 900 })
    await page.locator('[data-building="bar"]').click()
    await expect(page.locator('.social-npc-sprite')).toHaveCount(3)
    for (const name of ['Тирк', 'Barkeeper', 'Клерк Дорс']) {
      await page.getByRole('button', { name, exact: true }).click()
      await expect(page.locator('.social-speaker')).toHaveText(name)
    }
    const panel = await page.locator('#popover').boundingBox()
    const actions = await page.locator('.social-actions').boundingBox()
    expect(panel).not.toBeNull()
    expect(actions).not.toBeNull()
    expect(actions!.y + actions!.height).toBeLessThanOrEqual(panel!.y + panel!.height)
    await page.screenshot({ path: `test-results/visual/b8-earth-bar-${width}.png`, fullPage: true, animations: 'disabled' })
    await page.locator('#popover .close').click()
  }
})
```

Run from `ui-web`:

```bash
npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts -g "Earth bar"
```

Expected: FAIL because three separate NPC sprites do not exist.

- [ ] **Step 2: Сгенерировать чистый бар и три спрайта**

Фон без людей и текста:

```text
Elegant futuristic spaceport bar on Earth, intimate but spacious, long polished dark counter in the center, two empty guest positions at left and right, one empty bartender position behind the counter, panoramic night city glimpses, graphite and deep navy materials, restrained cobalt blue practical lights, cinematic realistic game environment, wide composition, no people, no text, no logos, no interface.
```

Создать прозрачные full-body спрайты: человек-бармен за стойкой, зелёный четырёхрукий Кси Тирк в одежде торговца, низкорослый плотный реглан Дорс в медно-оранжевой одежде клерка. Референсы: `characters/v3/human.png`, `characters/v3/ksi.png`, `characters/v3/reglane.png`. Не менять расу, одежду в нейтральный серый и не добавлять надписи.

- [ ] **Step 3: Подключить новый фон и спрайты без изменения действий**

В `socialScenes.bar` заменить `image` на `assets/procedural/venues/human/bar/earth-capital-v1.png`, alt на `Бар «Дальний причал» · синее освещение Земли`. Добавить:

```js
// Тирк
sprite: 'assets/procedural/npc/ksi/tirk.png'
// Barkeeper
sprite: 'assets/procedural/npc/human/barkeeper.png'
// Клерк Дорс
sprite: 'assets/procedural/npc/reglane/dors.png'
```

Сохранить существующие `id`, `name`, `role`, `quote`, `x`, `y`, `w`, `h` и `actions`. Если спрайт визуально не совпадает с hotspot, менять только координаты соответствующего NPC и затем повторять тест кликов.

Старые `b8-bar-interior.png` и `b8-archive-interior.png` не удалять.

- [ ] **Step 4: Запустить все автоматические проверки**

From repository root:

```bash
node --test ui-web/prototypes/tests/b8-palette.test.cjs
cd ui-web && npm run test:e2e -- e2e/b8-adaptive-palettes.spec.ts
```

Expected: unit 6 PASS; Playwright 3 PASS, 0 FAIL.

- [ ] **Step 5: Ручная визуальная приёмка B8**

Открыть B8 временно через `npm run dev -- --host 127.0.0.1 --port 4173`, проверить и затем остановить сервер:

1. Земля: синие акценты без сплошной синей заливки; естественные цвета звёзд и красные ошибки сохранены.
2. Правительство: просторный кабинет, два человека, читаемые hotspot-зоны и диалог.
3. Бар: три NPC стоят на своих местах, нет двойных запечённых персонажей и текста в фоне.
4. Настройки: все семь пресетов, независимые auto/fixed для космоса и планет, сохранение после reload.
5. 1440 × 900 и 1280 × 900: панели не перекрывают нижнюю навигацию, окна прокручиваются при необходимости.
6. Космос ↔ Земля: нет зелёной вспышки перед применением сохранённой палитры.

- [ ] **Step 6: Проверить diff и commit**

```bash
git diff --check -- ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-adaptive-palettes.spec.ts
git status --short
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-adaptive-palettes.spec.ts ui-web/prototypes/assets/procedural/venues/human/bar ui-web/prototypes/assets/procedural/npc/human/barkeeper.png ui-web/prototypes/assets/procedural/npc/ksi/tirk.png ui-web/prototypes/assets/procedural/npc/reglane/dors.png
git commit -m "Add Earth blue bar with replaceable NPCs"
```

В `git status` не добавлять ранее существовавшие изменения живого UI и других файлов, не входящие в этот план.
