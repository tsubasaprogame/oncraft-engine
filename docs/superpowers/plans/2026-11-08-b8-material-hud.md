# B8 Material HUD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить каноническому B8 материальные модульные рамки и короткие переходы, не меняя игровую логику, компоновку редакторских привязок и поведение команд.

**Architecture:** Существующие `.location-status`, `.utilities` и `.flight-actions` становятся тремя визуальными модулями без перемещения DOM-элементов. Общие material/motion tokens добавляются в `b8-ui-config.cjs` и распространяются существующим `B8Palette.applyPalette`; рамки и переходы реализуются CSS, а закрытие панели получает отменяемый визуальный таймер без параллельного игрового состояния.

**Tech Stack:** автономный HTML, CSS `color-mix`, vanilla JavaScript, Node `node:test`, Playwright, существующий Vite dev-server.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новые макеты не создавать.
- Не менять игровые правила, сохранения, сетевой обмен, corelib, `FlightSession` или render contract.
- Не копировать активы Blizzard; не добавлять Motion, Anime.js или сторонние assets в первом проходе.
- Не менять порядок utility-кнопок, hitbox, координаты editor layout или городских привязок.
- «Завершить ход»/«Пропустить ход» остаётся крайней справа; «На орбиту»/«К Земле» остаётся доступным.
- Декоративные pseudo-elements имеют `pointer-events: none`.
- Все новые цвета и длительности берутся из центральных tokens; `prefers-reduced-motion` отключает декоративное движение.
- После ручной проверки не оставлять запущенный dev-server.

---

### Task 1: Центральные material и motion tokens

**Files:**
- Modify: `ui-web/prototypes/b8-ui-config.cjs:37-61`
- Modify: `ui-web/prototypes/b8-palette.cjs:11-16`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`

**Interfaces:**
- Produces: `B8UIConfig.hudTokens: Readonly<Record<string,string>>` — материальные CSS custom properties.
- Produces: `B8UIConfig.motion: { pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 }`.
- Produces: каждая запись `B8Palette.PALETTES[id]` включает palette, space и hud tokens.

- [ ] **Step 1: Write the failing test**

Append to `ui-web/prototypes/tests/b8-ui-config.test.cjs`:

```js
test('material and motion tokens are shared by every palette', () => {
  assert.deepEqual(config.motion, { pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 })
  for (const token of [
    '--hud-edge-dark', '--hud-edge-mid', '--hud-edge-light',
    '--hud-surface', '--hud-inset', '--hud-shadow',
  ]) assert.equal(typeof config.hudTokens[token], 'string', token)
  const { PALETTES } = require('../b8-palette.cjs')
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--hud-edge-mid'], config.hudTokens['--hud-edge-mid'], id)
    assert.equal(palette['--hud-surface'], config.hudTokens['--hud-surface'], id)
  }
})
```

- [ ] **Step 2: Run test to verify it fails**

Run from `ui-web`:

```bash
node --test prototypes/tests/b8-ui-config.test.cjs
```

Expected: FAIL with `Cannot read properties of undefined` or unequal `config.motion`.

- [ ] **Step 3: Add the shared configuration**

Insert before `defaults` in `ui-web/prototypes/b8-ui-config.cjs`:

```js
    hudTokens: Object.freeze({
      '--hud-edge-dark': 'color-mix(in srgb,var(--bg) 82%,var(--accent))',
      '--hud-edge-mid': 'color-mix(in srgb,var(--muted) 46%,var(--accent))',
      '--hud-edge-light': 'color-mix(in srgb,var(--accent-strong) 56%,var(--ink))',
      '--hud-surface': 'linear-gradient(180deg,color-mix(in srgb,var(--panel-raised) 96%,var(--accent)),color-mix(in srgb,var(--panel) 94%,var(--bg)))',
      '--hud-inset': 'rgb(var(--accent-rgb)/.13)',
      '--hud-shadow': '0 10px 28px rgb(0 0 0/.42)',
    }),
    motion: Object.freeze({ pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 }),
```

Change palette composition in `ui-web/prototypes/b8-palette.cjs` to:

```js
      Object.freeze({ ...palette.tokens, ...config.spaceTokens, ...config.hudTokens }),
```

- [ ] **Step 4: Run focused and prototype unit tests**

Run from `ui-web`:

```bash
node --test prototypes/tests/b8-ui-config.test.cjs
node --test prototypes/tests/*.test.cjs
```

Expected: all tests PASS; no existing palette or settings assertions change.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-ui-config.cjs ui-web/prototypes/b8-palette.cjs ui-web/prototypes/tests/b8-ui-config.test.cjs
git commit -m "Add shared B8 HUD material tokens"
```

---

### Task 2: Три материальных модуля и внешняя рамка панелей

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:340-347,431-436`
- Test: `ui-web/e2e/b8-material-hud.spec.ts` (create)

**Interfaces:**
- Consumes: `B8Palette.PALETTES[id]` with `--hud-*` tokens from Task 1.
- Produces: `[data-hud-module="navigation" | "context" | "commands"]` on the three existing direct children of `.city-bottom`.
- Produces: material appearance on `.city-bottom > [data-hud-module]` and `.popover`, without new interactive elements.

- [ ] **Step 1: Write the failing browser test**

Create `ui-web/e2e/b8-material-hud.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('three existing dock groups have non-interactive material frames', async ({ page }) => {
  await page.goto(prototype)
  const modules = page.locator('.city-bottom > [data-hud-module]')
  await expect(modules).toHaveCount(3)
  await expect(modules.nth(0)).toHaveAttribute('data-hud-module', 'navigation')
  await expect(modules.nth(1)).toHaveAttribute('data-hud-module', 'context')
  await expect(modules.nth(2)).toHaveAttribute('data-hud-module', 'commands')
  for (let index = 0; index < 3; index += 1) {
    const module = modules.nth(index)
    await expect(module).toHaveCSS('position', 'relative')
    expect(await module.evaluate(el => getComputedStyle(el, '::before').pointerEvents)).toBe('none')
    expect(await module.evaluate(el => getComputedStyle(el).boxShadow)).not.toBe('none')
  }
  await expect(page.locator('#turn-action')).toBeVisible()
  await expect(page.locator('#context-action')).toBeVisible()
})

test('popover uses the shared material surface in city and space palettes', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'morn', planet: 'ksi' })))
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('news'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await expect(page.locator('#popover')).toHaveCSS('position', 'absolute')
  expect(await page.locator('#popover').evaluate(el => getComputedStyle(el).backgroundImage)).toContain('linear-gradient')
  await page.evaluate(() => { (window as any).closeBuilding(); (window as any).enterSpace(); (window as any).openBuilding('news') })
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  await expect(page.locator('#popover')).toBeVisible()
})
```

- [ ] **Step 2: Run test to verify it fails**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-material-hud.spec.ts
```

Expected: first test FAILS because `[data-hud-module]` has count `0`.

- [ ] **Step 3: Mark the existing groups without reordering them**

In the existing `.city-bottom` markup, change only the opening tags:

```html
<div class="city-bottom"><div class="location-status" data-hud-module="navigation">
```

```html
</div><nav class="utilities" data-hud-module="context" aria-label="Основные разделы">
```

```html
</nav><div class="flight-actions" data-hud-module="commands">
```

Do not move any button or change its `onclick`, `data-utility`, id, or aria-label.

- [ ] **Step 4: Add the material frame CSS**

Append a new `<style>` immediately after the existing final prototype style and before `</head>`:

```html
<style>
/* B8 material HUD: decor only; interaction remains with existing controls. */
.city-bottom{height:64px;gap:10px;padding:6px 10px;border-top-color:var(--hud-edge-dark);background:color-mix(in srgb,var(--bg) 96%,var(--accent))}
.city-scene,.space-scene{inset:0 0 64px}.modal-shade,.radial-menu{bottom:64px}
.city-bottom>[data-hud-module]{position:relative;min-height:46px;border:1px solid var(--hud-edge-mid);border-radius:4px;background:var(--hud-surface);box-shadow:var(--hud-shadow),inset 0 1px 0 var(--hud-inset),inset 0 0 0 1px var(--hud-edge-dark)}
.city-bottom>[data-hud-module]::before{position:absolute;inset:3px;border-top:1px solid var(--hud-inset);border-radius:2px;content:"";pointer-events:none}
.city-bottom>.location-status{padding:4px}.city-bottom>.utilities{padding:4px 8px}.city-bottom>.flight-actions{padding:4px 6px}
.popover{border-color:var(--hud-edge-mid);background:var(--hud-surface);box-shadow:0 24px 72px rgb(0 0 0/.64),inset 0 1px 0 var(--hud-inset),inset 0 0 0 2px var(--hud-edge-dark)}
.popover::before{width:64px;height:2px;background:var(--hud-edge-light);box-shadow:0 0 12px rgb(var(--accent-rgb)/.28);pointer-events:none}
@media(max-width:760px){.city-bottom{gap:6px;padding-right:6px;padding-left:6px}.city-bottom>.utilities{padding-right:4px;padding-left:4px}}
</style>
```

- [ ] **Step 5: Run the focused test and inspect the result**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-material-hud.spec.ts
```

Expected: both tests PASS. Save city and space screenshots during implementation inspection to `ui-web/test-results/visual/b8-material-city.png` and `b8-material-space.png`; verify visually that the world remains dominant and the turn action remains rightmost.

- [ ] **Step 6: Run regression checks and commit**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-space-hud-declutter.spec.ts e2e/b8-hud-layout-editor.spec.ts e2e/b8-palette-panels.spec.ts
```

Expected: all selected tests PASS.

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Add material frames to B8 HUD modules"
```

---

### Task 3: Централизованные переходы и reduced-motion

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:37-44,432,561-563,1240-1255`
- Test: `ui-web/e2e/b8-material-hud.spec.ts`

**Interfaces:**
- Consumes: `B8UIConfig.motion` from Task 1 and `.popover` from Task 2.
- Produces: CSS variables `--b8-motion-press`, `--b8-motion-hover`, `--b8-motion-panel`, `--b8-motion-stagger`.
- Produces: `cancelPanelClose(): void` and `closePanelVisual(): void`; only visual hiding is deferred, game/demo state changes remain synchronous.

- [ ] **Step 1: Write failing motion tests**

Append to `ui-web/e2e/b8-material-hud.spec.ts`:

```ts
test('panel exit is cancelable by immediate reopen and motion tokens are applied', async ({ page }) => {
  await page.goto(prototype)
  const tokens = await page.evaluate(() => ({
    press: document.documentElement.style.getPropertyValue('--b8-motion-press'),
    hover: document.documentElement.style.getPropertyValue('--b8-motion-hover'),
    panel: document.documentElement.style.getPropertyValue('--b8-motion-panel'),
    stagger: document.documentElement.style.getPropertyValue('--b8-motion-stagger'),
  }))
  expect(tokens).toEqual({ press: '100ms', hover: '140ms', panel: '200ms', stagger: '28ms' })
  await page.evaluate(() => (window as any).openBuilding('news'))
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toHaveClass(/hud-closing/)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
  await expect(page.locator('#popover')).not.toHaveClass(/hud-closing/)
  await page.waitForTimeout(260)
  await expect(page.locator('#popover')).toBeVisible()
})

test('reduced motion removes decorative transitions and hides immediately', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('news'))
  await expect(page.locator('#popover')).toHaveCSS('animation-name', 'none')
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toBeHidden()
  await page.evaluate(() => (window as any).enterSpace())
  await expect(page.locator('#space-scene')).toHaveCSS('animation-name', 'none')
})
```

- [ ] **Step 2: Run tests to verify they fail**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-material-hud.spec.ts
```

Expected: token assertion FAILS because the four inline custom properties are empty; no `hud-closing` class exists yet.

- [ ] **Step 3: Apply motion tokens from the existing UI configuration**

Append to `applyB8ModeTokens()` after the existing mode properties:

```js
  for (const [name, value] of Object.entries(b8UiConfig().motion)) {
    style.setProperty('--b8-motion-' + name.replace(/Ms$/, ''), value + 'ms')
  }
```

The emitted names are exactly `press`, `hover`, `panel`, and `stagger`.

- [ ] **Step 4: Add enter, exit, press and stagger CSS**

Append inside the material `<style>` from Task 2:

```css
.popover{animation:b8-panel-enter var(--b8-motion-panel) cubic-bezier(.2,.75,.25,1)}
.popover.hud-closing{pointer-events:none;animation:b8-panel-exit var(--b8-motion-panel) ease-in forwards}
.utility.icon-button,.skip-turn,.takeoff,.menu-launcher{transition:color var(--b8-motion-hover),border-color var(--b8-motion-hover),background var(--b8-motion-hover),box-shadow var(--b8-motion-hover),transform var(--b8-motion-press)}
.utility.icon-button:active,.skip-turn:active,.takeoff:active,.menu-launcher:active{transform:translateY(1px)}
.utilities>.utility{animation:b8-control-enter var(--b8-motion-panel) backwards}
.utilities>.utility:nth-child(2){animation-delay:calc(var(--b8-motion-stagger)*1)}
.utilities>.utility:nth-child(3){animation-delay:calc(var(--b8-motion-stagger)*2)}
.utilities>.utility:nth-child(4){animation-delay:calc(var(--b8-motion-stagger)*3)}
.utilities>.utility:nth-child(n+5){animation-delay:calc(var(--b8-motion-stagger)*4)}
@keyframes b8-panel-enter{from{opacity:0;transform:translateY(6px)}to{opacity:1;transform:translateY(0)}}
@keyframes b8-panel-exit{from{opacity:1;transform:translateY(0)}to{opacity:0;transform:translateY(4px)}}
@keyframes b8-control-enter{from{opacity:0;transform:translateY(3px)}to{opacity:1;transform:translateY(0)}}
@media(prefers-reduced-motion:reduce){.popover,.popover.hud-closing,.utilities>.utility{animation:none}.utility.icon-button,.skip-turn,.takeoff,.menu-launcher{transition:none}}
```

- [ ] **Step 5: Implement cancelable visual closing**

Insert before `openBuilding(id)`:

```js
let panelCloseTimer=0;
function cancelPanelClose(){clearTimeout(panelCloseTimer);panelCloseTimer=0;panel.classList.remove('hud-closing');}
function closePanelVisual(){
 cancelPanelClose();
 if(matchMedia('(prefers-reduced-motion: reduce)').matches){panel.classList.add('hidden');return;}
 panel.classList.add('hud-closing');
 panelCloseTimer=setTimeout(()=>{panel.classList.add('hidden');panel.classList.remove('hud-closing');panelCloseTimer=0;},b8UiConfig().motion.panelMs);
}
```

Call `cancelPanelClose()` as the first statement of `openBuilding(id)`. In `closeBuilding()`, replace only `panel.classList.add('hidden')` with `closePanelVisual()`; keep every other statement and its order unchanged.

- [ ] **Step 6: Run motion and interaction tests**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-material-hud.spec.ts e2e/b8-utility-panels.spec.ts e2e/b8-building-toggle.spec.ts e2e/b8-hud-layout-editor.spec.ts
```

Expected: all selected tests PASS, including immediate reopen and reduced-motion.

- [ ] **Step 7: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Add restrained motion to B8 material HUD"
```

---

### Task 4: Визуальная приёмка и полный регрессионный прогон

**Files:**
- Test: `ui-web/e2e/b8-material-hud.spec.ts`
- Inspect: `ui-web/test-results/visual/b8-material-*.png`

**Interfaces:**
- Consumes: completed material and motion system from Tasks 1–3.
- Produces: visual evidence for human/Ksi, city/space and editor, plus fresh unit/E2E results.

- [ ] **Step 1: Add visual coverage**

Append to `ui-web/e2e/b8-material-hud.spec.ts`:

```ts
test('material HUD visual matrix remains stable', async ({ page }) => {
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.screenshot({ path: `test-results/visual/b8-material-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-material-${race}-space.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).setB8EditorMode(true))
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
  await page.screenshot({ path: 'test-results/visual/b8-material-editor.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => (window as any).setB8EditorMode(false))
})
```

- [ ] **Step 2: Run the visual matrix and inspect images**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-material-hud.spec.ts
```

Expected: all tests PASS and five PNG files exist. Open every generated PNG; confirm no clipped tooltip, unexpected scroll, hidden turn/context action, obscured editor control, or decorative interception is visible.

- [ ] **Step 3: Run all prototype unit tests**

Run from `ui-web`:

```bash
node --test prototypes/tests/*.test.cjs
```

Expected: all discovered prototype unit tests PASS. Record the actual number printed by Node rather than copying a previous count.

- [ ] **Step 4: Run the complete E2E suite**

Run from `ui-web`:

```bash
npm run test:e2e
```

Expected: all Playwright tests PASS. If a regression appears, compare the failing interaction against Global Constraints and correct only the responsible material/motion CSS or visual-close code before rerunning the affected test and full suite.

- [ ] **Step 5: Verify final diff and commit**

Run from repository root:

```bash
git diff --check
git status --short
```

Expected: no whitespace errors; only intended B8, token and test files are modified. Stop any manually started dev-server after browser inspection.

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Verify B8 material HUD across scenes"
```
