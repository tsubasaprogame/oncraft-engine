# B8 Race Frames and Motion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Завершить материальные рамки B8 и добавить независимо настраиваемые расовые motion-пресеты без изменения игровой компоновки и логики.

**Architecture:** `b8-ui-config.cjs` хранит материалы, motion-presets и appearance defaults. Новый чистый UMD-resolver `b8-appearance.cjs` применяет выбранные tokens к root; существующий settings store сохраняет appearance, а канонический HTML только отображает результат через CSS и существующие события.

**Tech Stack:** автономный HTML/CSS/vanilla JS, Node `node:test`, Playwright, существующий Vite.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новые макеты и сторонние пакеты не создавать.
- Не менять игровые правила, Save Format v1, сеть, corelib, `FlightSession`, render contract, DOM-порядок и hitbox.
- Utility остаются 34 × 34 px с шагом 40 px; позиции NPC и editor overrides не меняются.
- Цвет, frame и motion независимы; `auto` использует фактический `data-palette`.
- Decorative pseudo-elements имеют `pointer-events: none`; новых постоянных декоративных циклов нет.
- OS reduced-motion, пользовательский reduced-motion и `motion: off` отключают CSS/canvas декор без блокировки действий.
- Все новые визуальные параметры находятся в центральном каталоге; после проверок не оставлять самостоятельно запущенный dev-server.

---

### Task 1: Каталог материалов, motion-presets и settings schema

**Files:**
- Modify: `ui-web/prototypes/b8-ui-config.cjs`
- Modify: `ui-web/prototypes/b8-ui-settings.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-settings.test.cjs`

**Interfaces:**
- Produces: `config.appearance = {frame:'auto', motion:'auto', reducedMotion:false}`.
- Produces: `config.motionPresets[id].tokens` for every palette and `off`.
- Produces: material tokens `--hud-bevel`, `--hud-ornament`, `--hud-inner-rim` for every palette.
- Consumes: existing versioned overrides and paletteSettings; storage format version stays 1.

- [ ] **Step 1: Write failing catalogue tests**

Append to `b8-ui-config.test.cjs`:

```js
test('appearance presets are complete distinct and independently selectable', () => {
  assert.deepEqual(config.appearance, { frame: 'auto', motion: 'auto', reducedMotion: false })
  const requiredFrame = ['--hud-bevel', '--hud-ornament', '--hud-inner-rim']
  const requiredMotion = [
    '--b8-motion-press', '--b8-motion-hover', '--b8-motion-panel', '--b8-motion-stagger',
    '--hud-motion-ease', '--hud-enter-x', '--hud-enter-y', '--hud-enter-scale',
    '--hud-exit-x', '--hud-exit-y', '--hud-exit-scale', '--hud-control-y', '--hud-context-scale',
  ]
  const signatures = new Set()
  for (const id of Object.keys(config.palettes)) {
    for (const token of requiredFrame) assert.equal(typeof config.hudMaterials[id][token], 'string', `${id}:${token}`)
    assert.equal(typeof config.motionPresets[id].label, 'string')
    for (const token of requiredMotion) assert.equal(typeof config.motionPresets[id].tokens[token], 'string', `${id}:${token}`)
    signatures.add(JSON.stringify(config.motionPresets[id].tokens))
  }
  assert.equal(signatures.size, Object.keys(config.palettes).length)
  for (const token of requiredMotion) assert.equal(typeof config.motionPresets.off.tokens[token], 'string', `off:${token}`)
})
```

Append to `b8-ui-settings.test.cjs`:

```js
test('appearance survives round trip and invalid presets are atomic', () => {
  const { settings } = fixture()
  settings.apply({ appearance: { frame: 'ksi', motion: 'kovanye', reducedMotion: true } })
  assert.deepEqual(settings.get().config.appearance, { frame: 'ksi', motion: 'kovanye', reducedMotion: true })
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ appearance: { frame: 'unknown' } }), /appearance.frame/)
  assert.throws(() => settings.apply({ appearance: { motion: 'unknown' } }), /appearance.motion/)
  assert.equal(settings.exportSettings(), before)
  const target = fixture()
  target.settings.importSettings(before)
  assert.deepEqual(target.settings.get().config.appearance, { frame: 'ksi', motion: 'kovanye', reducedMotion: true })
})
```

- [ ] **Step 2: Run tests to verify RED**

Run from `ui-web`:

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-ui-settings.test.cjs
```

Expected: FAIL because appearance and motionPresets are absent.

- [ ] **Step 3: Add frame tokens and appearance defaults**

Add to every `hudMaterials[id]`:

```js
'--hud-inner-rim': 'rgb(var(--accent-rgb)/.16)',
'--hud-bevel': 'linear-gradient(105deg,rgb(255 255 255/.045),transparent 24%,transparent 76%,rgb(0 0 0/.1))',
'--hud-ornament': 'radial-gradient(circle at 6px 6px,var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at calc(100% - 6px) 6px,var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at 6px calc(100% - 6px),var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at calc(100% - 6px) calc(100% - 6px),var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px)',
```

Vary `--hud-bevel` direction/opacity and ornament geometry per race while retaining those exact token names. Use no literal accent colors: derive ornament from `var(--hud-rim)`, `var(--hud-edge-light)` and `rgb(var(--accent-rgb)/...)`.

Add after `motion`:

```js
appearance: Object.freeze({ frame: 'auto', motion: 'auto', reducedMotion: false }),
motionPresets: Object.freeze({
  human: Object.freeze({ label: 'Люди · точный импульс', tokens: Object.freeze({
    '--b8-motion-press':'100ms','--b8-motion-hover':'140ms','--b8-motion-panel':'200ms','--b8-motion-stagger':'28ms',
    '--hud-motion-ease':'cubic-bezier(.2,.75,.25,1)','--hud-enter-x':'0px','--hud-enter-y':'6px','--hud-enter-scale':'.996',
    '--hud-exit-x':'0px','--hud-exit-y':'4px','--hud-exit-scale':'.998','--hud-control-y':'3px','--hud-context-scale':'1.015',
  }) }),
  reglane: Object.freeze({ label: 'Регланы · медный разгон', tokens: Object.freeze({
    '--b8-motion-press':'120ms','--b8-motion-hover':'170ms','--b8-motion-panel':'260ms','--b8-motion-stagger':'24ms',
    '--hud-motion-ease':'cubic-bezier(.22,.68,.28,1)','--hud-enter-x':'-7px','--hud-enter-y':'2px','--hud-enter-scale':'.992',
    '--hud-exit-x':'5px','--hud-exit-y':'2px','--hud-exit-scale':'.996','--hud-control-y':'2px','--hud-context-scale':'1.01',
  }) }),
  ksi: Object.freeze({ label: 'Кси · выращивание формы', tokens: Object.freeze({
    '--b8-motion-press':'110ms','--b8-motion-hover':'180ms','--b8-motion-panel':'320ms','--b8-motion-stagger':'42ms',
    '--hud-motion-ease':'cubic-bezier(.16,.84,.3,1)','--hud-enter-x':'0px','--hud-enter-y':'10px','--hud-enter-scale':'.975',
    '--hud-exit-x':'0px','--hud-exit-y':'8px','--hud-exit-scale':'.982','--hud-control-y':'6px','--hud-context-scale':'1.022',
  }) }),
  morn: Object.freeze({ label: 'Морн · мягкое почкование', tokens: Object.freeze({
    '--b8-motion-press':'130ms','--b8-motion-hover':'190ms','--b8-motion-panel':'280ms','--b8-motion-stagger':'32ms',
    '--hud-motion-ease':'cubic-bezier(.3,.7,.2,1)','--hud-enter-x':'0px','--hud-enter-y':'3px','--hud-enter-scale':'1.006',
    '--hud-exit-x':'0px','--hud-exit-y':'2px','--hud-exit-scale':'1.004','--hud-control-y':'2px','--hud-context-scale':'.992',
  }) }),
  tikhie: Object.freeze({ label: 'Тихие · герметичный контур', tokens: Object.freeze({
    '--b8-motion-press':'80ms','--b8-motion-hover':'120ms','--b8-motion-panel':'180ms','--b8-motion-stagger':'16ms',
    '--hud-motion-ease':'cubic-bezier(.4,0,.2,1)','--hud-enter-x':'0px','--hud-enter-y':'0px','--hud-enter-scale':'.994',
    '--hud-exit-x':'0px','--hud-exit-y':'0px','--hud-exit-scale':'.996','--hud-control-y':'0px','--hud-context-scale':'1.006',
  }) }),
  kovanye: Object.freeze({ label: 'Кованые · кузнечный удар', tokens: Object.freeze({
    '--b8-motion-press':'70ms','--b8-motion-hover':'100ms','--b8-motion-panel':'150ms','--b8-motion-stagger':'12ms',
    '--hud-motion-ease':'cubic-bezier(.2,.9,.3,1)','--hud-enter-x':'0px','--hud-enter-y':'4px','--hud-enter-scale':'.985',
    '--hud-exit-x':'0px','--hud-exit-y':'-2px','--hud-exit-scale':'.99','--hud-control-y':'3px','--hud-context-scale':'1.012',
  }) }),
  'classic-green': Object.freeze({ label: 'B8 · сдержанный импульс', tokens: Object.freeze({
    '--b8-motion-press':'90ms','--b8-motion-hover':'130ms','--b8-motion-panel':'220ms','--b8-motion-stagger':'20ms',
    '--hud-motion-ease':'cubic-bezier(.25,.7,.3,1)','--hud-enter-x':'0px','--hud-enter-y':'4px','--hud-enter-scale':'.998',
    '--hud-exit-x':'0px','--hud-exit-y':'3px','--hud-exit-scale':'.999','--hud-control-y':'2px','--hud-context-scale':'1.008',
  }) }),
  off: Object.freeze({ label: 'Без анимации', tokens: Object.freeze({
    '--b8-motion-press':'0ms','--b8-motion-hover':'0ms','--b8-motion-panel':'0ms','--b8-motion-stagger':'0ms',
    '--hud-motion-ease':'linear','--hud-enter-x':'0px','--hud-enter-y':'0px','--hud-enter-scale':'1',
    '--hud-exit-x':'0px','--hud-exit-y':'0px','--hud-exit-scale':'1','--hud-control-y':'0px','--hud-context-scale':'1',
  }) }),
}),
```

Каждый preset содержит полный набор строковых tokens; все семь расовых signatures различны.

- [ ] **Step 4: Include and validate appearance in the existing store**

In `effective()` and `apply()` add `appearance: config.appearance` beside `modes`, `text`, `content`. Add:

```js
function validateAppearance(config) {
  const { frame, motion } = config.appearance
  if (!['auto', ...Object.keys(config.hudMaterials)].includes(frame)) throw new Error(`unknown appearance.frame ${frame}`)
  if (!['auto', ...Object.keys(config.motionPresets)].includes(motion)) throw new Error(`unknown appearance.motion ${motion}`)
}
```

Call `validateAppearance(result)` from `effective()` before returning. Existing merge type checks validate `reducedMotion` as boolean.

- [ ] **Step 5: Run focused and all unit tests**

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-ui-settings.test.cjs
node --test prototypes/tests/*.test.cjs
```

Expected: all PASS.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/b8-ui-config.cjs ui-web/prototypes/b8-ui-settings.cjs ui-web/prototypes/tests/b8-ui-config.test.cjs ui-web/prototypes/tests/b8-ui-settings.test.cjs
git commit -m "Add independent B8 appearance preset catalog"
```

---

### Task 2: Чистый appearance resolver и рабочие настройки

**Files:**
- Create: `ui-web/prototypes/b8-appearance.cjs`
- Create: `ui-web/prototypes/tests/b8-appearance.test.cjs`
- Modify: `ui-web/prototypes/city-command-center-v8.html:7-56,938-959,1080-1084`
- Test: `ui-web/e2e/b8-ui-settings.spec.ts`

**Interfaces:**
- Produces: `B8Appearance.applyAppearance(root, {config, paletteId, systemReducedMotion})` returning `{frame,motion,reducedMotion}`.
- Produces: `changeB8Appearance(key, value)` and `b8ReducedMotion()`.
- Consumes: `b8UiConfig().appearance`, `hudMaterials`, `motionPresets` and actual palette id.

- [ ] **Step 1: Write failing resolver tests**

Create `b8-appearance.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { applyAppearance } = require('../b8-appearance.cjs')

function root() {
  return { dataset: {}, values: {}, style: { setProperty(key, value) { this.values[key] = value } } }
}

test('auto follows the resolved palette while explicit presets stay independent', () => {
  const target = root()
  assert.deepEqual(applyAppearance(target, { config, paletteId: 'morn', systemReducedMotion: false }), { frame: 'morn', motion: 'morn', reducedMotion: false })
  const explicit = { ...config, appearance: { frame: 'ksi', motion: 'kovanye', reducedMotion: false } }
  assert.deepEqual(applyAppearance(target, { config: explicit, paletteId: 'morn', systemReducedMotion: false }), { frame: 'ksi', motion: 'kovanye', reducedMotion: false })
  assert.equal(target.dataset.hudFrame, 'ksi')
  assert.equal(target.dataset.hudMotion, 'kovanye')
  assert.equal(target.style.values['--hud-corner-radius'], config.hudMaterials.ksi['--hud-corner-radius'])
  assert.equal(target.style.values['--b8-motion-panel'], '150ms')
})

test('off user and system reduced motion are explicit and disable timing', () => {
  for (const input of [
    { config: { ...config, appearance: { frame: 'auto', motion: 'off', reducedMotion: false } }, paletteId: 'human', systemReducedMotion: false },
    { config: { ...config, appearance: { frame: 'auto', motion: 'auto', reducedMotion: true } }, paletteId: 'human', systemReducedMotion: false },
    { config, paletteId: 'human', systemReducedMotion: true },
  ]) {
    const target = root()
    const result = applyAppearance(target, input)
    assert.equal(result.reducedMotion, true)
    assert.equal(target.dataset.reducedMotion, 'true')
  }
})
```

- [ ] **Step 2: Run resolver test to verify RED**

```bash
node --test prototypes/tests/b8-appearance.test.cjs
```

Expected: FAIL because `b8-appearance.cjs` does not exist.

- [ ] **Step 3: Implement the small UMD resolver**

Create `b8-appearance.cjs` using the existing UMD pattern:

```js
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Appearance = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  function applyAppearance(rootElement, input) {
    const { config, paletteId, systemReducedMotion = false } = input
    const choice = config.appearance
    const frame = choice.frame === 'auto' && Object.hasOwn(config.hudMaterials, paletteId) ? paletteId : choice.frame
    const motion = choice.motion === 'auto' && Object.hasOwn(config.motionPresets, paletteId) ? paletteId : choice.motion
    const safeFrame = Object.hasOwn(config.hudMaterials, frame) ? frame : 'human'
    const safeMotion = Object.hasOwn(config.motionPresets, motion) ? motion : 'off'
    const reducedMotion = Boolean(systemReducedMotion || choice.reducedMotion || safeMotion === 'off')
    rootElement.dataset.hudFrame = safeFrame
    rootElement.dataset.hudMotion = safeMotion
    rootElement.dataset.reducedMotion = String(reducedMotion)
    for (const [name, value] of Object.entries(config.hudMaterials[safeFrame])) rootElement.style.setProperty(name, value)
    for (const [name, value] of Object.entries(config.motionPresets[safeMotion].tokens)) rootElement.style.setProperty(name, value)
    return { frame: safeFrame, motion: safeMotion, reducedMotion }
  }
  return { applyAppearance }
})
```

- [ ] **Step 4: Add failing browser coverage for independent settings**

Append to `b8-ui-settings.spec.ts`:

```ts
test('frame motion and palette change independently and survive reload', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'ksi', motion: 'kovanye' }, paletteSettings: { space: 'morn', planet: 'morn' } }))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  await expect(page.locator('html')).toHaveAttribute('data-hud-frame', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-hud-motion', 'kovanye')
  expect(await page.evaluate(() => document.documentElement.style.getPropertyValue('--b8-motion-panel'))).toBe('150ms')
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-hud-frame', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-hud-motion', 'kovanye')
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-appearance="frame"]')).toHaveValue('ksi')
  await expect(page.locator('[data-appearance="motion"]')).toHaveValue('kovanye')
  await page.locator('[data-appearance="motion"]').selectOption('off')
  await expect(page.locator('html')).toHaveAttribute('data-reduced-motion', 'true')
  await page.evaluate(() => (window as any).closeBuilding())
  await expect(page.locator('#popover')).toBeHidden()
})
```

- [ ] **Step 5: Run browser test to verify RED**

```bash
npx playwright test e2e/b8-ui-settings.spec.ts --grep "independently"
```

Expected: FAIL because datasets and settings controls are absent.

- [ ] **Step 6: Wire resolver and controls without changing existing palette controls**

Load `b8-appearance.cjs` after `b8-palette.cjs`. Add:

```js
window.b8ReducedMotion = () => document.documentElement.dataset.reducedMotion === 'true' || matchMedia('(prefers-reduced-motion: reduce)').matches
```

At the end of `refreshB8Palette`, apply `B8Appearance.applyAppearance(document.documentElement, {config:b8UiConfig(), paletteId:id, systemReducedMotion:matchMedia('(prefers-reduced-motion: reduce)').matches})` and return id. In `refreshB8UI`, call `applyB8ModeTokens()` before `refreshB8Palette()` so preset motion wins over base timing.

Render two settings rows with `select[data-appearance="frame"|"motion"]`, options `auto` plus catalogue ids (`off` only for motion), current values from `b8UiConfig().appearance`, and `onchange="changeB8Appearance('frame'|'motion',this.value)"`. Bind the existing reduced-motion checkbox to the current boolean and `onchange="changeB8Appearance('reducedMotion',this.checked)"`.

Implement:

```js
function changeB8Appearance(key,value){B8UI.apply({appearance:{[key]:value}})}
```

Replace every JavaScript `matchMedia('(prefers-reduced-motion: reduce)').matches` used by scene/canvas/close behavior with `b8ReducedMotion()`, except the input passed by `refreshB8Palette`. In `closePanelVisual`, parse the active `--b8-motion-panel` value for the visual timer instead of always using `config.motion.panelMs`.

- [ ] **Step 7: Run resolver, settings and interaction tests**

```bash
node --test prototypes/tests/b8-appearance.test.cjs prototypes/tests/b8-ui-settings.test.cjs
npx playwright test e2e/b8-ui-settings.spec.ts e2e/b8-adaptive-palettes.spec.ts e2e/b8-utility-panels.spec.ts
```

Expected: all PASS; export/import and immediate close/reopen keep working.

- [ ] **Step 8: Commit**

```bash
git add ui-web/prototypes/b8-appearance.cjs ui-web/prototypes/tests/b8-appearance.test.cjs ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-ui-settings.spec.ts
git commit -m "Add independent B8 frame and motion settings"
```

---

### Task 3: Законченные рамки и событийные переходы

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:367-400`
- Test: `ui-web/e2e/b8-material-hud.spec.ts`

**Interfaces:**
- Consumes: frame/motion tokens and root datasets from Tasks 1–2.
- Produces: non-interactive ornament on large frames and token-driven panel/module/context transitions.

- [ ] **Step 1: Write failing frame and motion tests**

Append to `b8-material-hud.spec.ts`:

```ts
test('large frames expose race ornaments and token-driven motion without intercepting input', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'ksi', motion: 'ksi' } }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  const popover = page.locator('#popover')
  const decoration = await popover.evaluate(element => ({
    events: getComputedStyle(element, '::after').pointerEvents,
    image: getComputedStyle(element, '::after').backgroundImage,
    timing: getComputedStyle(element).animationTimingFunction,
    duration: getComputedStyle(element).animationDuration,
  }))
  expect(decoration.events).toBe('none')
  expect(decoration.image).toContain('radial-gradient')
  expect(decoration.duration).toBe('320ms')
  await expect(page.locator('[data-hud-module="context"]')).toHaveCSS('animation-name', 'b8-module-activate')
  await page.screenshot({ path: 'test-results/visual/b8-final-frame-ksi.png', fullPage: true, animations: 'disabled' })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await expect(popover).toHaveCSS('animation-name', 'none')
})
```

- [ ] **Step 2: Run test to verify RED**

```bash
npx playwright test e2e/b8-material-hud.spec.ts --grep "race ornaments"
```

Expected: FAIL because popover `::after`, shared keyframe and final timing are absent.

- [ ] **Step 3: Apply final material and motion CSS**

Update large-module and popover rules to use `--hud-bevel`, `--hud-inner-rim` and `--hud-ornament`. Add ornament to `.city-dock::after` and `.popover::after`:

```css
.city-dock::after,.popover::after{position:absolute;inset:1px;border:1px solid var(--hud-inner-rim);border-radius:inherit;background:var(--hud-ornament);content:"";pointer-events:none}
```

Use these shared transitions:

```css
.popover,.popover.compact-panel{animation:b8-panel-enter var(--b8-motion-panel) var(--hud-motion-ease)}
.popover.hud-closing{pointer-events:none;animation:b8-panel-exit var(--b8-motion-panel) ease-in forwards}
.city-bottom>[data-hud-module].hud-module-active{animation:b8-module-activate var(--b8-motion-panel) var(--hud-motion-ease)}
.space-scene{animation-name:b8-context-enter}
@keyframes b8-panel-enter{from{opacity:0;transform:translate(var(--hud-enter-x),var(--hud-enter-y)) scale(var(--hud-enter-scale))}to{opacity:1;transform:translate(0,0) scale(1)}}
@keyframes b8-panel-exit{from{opacity:1;transform:translate(0,0) scale(1)}to{opacity:0;transform:translate(var(--hud-exit-x),var(--hud-exit-y)) scale(var(--hud-exit-scale))}}
@keyframes b8-control-enter{from{opacity:0;transform:translateY(var(--hud-control-y))}to{opacity:1;transform:translateY(0)}}
@keyframes b8-module-activate{from{filter:brightness(1.28)}to{filter:brightness(1)}}
@keyframes b8-context-enter{from{opacity:0;transform:scale(var(--hud-context-scale))}to{opacity:1;transform:scale(1)}}
html[data-reduced-motion="true"] *{animation:none!important;transition:none!important}
@media(prefers-reduced-motion:reduce){.city-dock::after,.popover::after{animation:none}}
```

Keep existing reduced-motion rules, utility geometry and `.icon-button:after` tooltip behavior. Do not add decoration around each small control.

- [ ] **Step 4: Run focused and interaction tests**

```bash
npx playwright test e2e/b8-material-hud.spec.ts e2e/b8-ui-settings.spec.ts e2e/b8-hud-layout-editor.spec.ts e2e/b8-editor-placement-grid.spec.ts e2e/b8-palette-panels.spec.ts
```

Expected: all PASS; close/reopen, reduced motion and editor hit targets remain intact.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Finish B8 race frames and event motion"
```

---

### Task 4: Полная визуальная матрица и регресс

**Files:**
- Modify: `ui-web/e2e/b8-material-hud.spec.ts`
- Inspect: `ui-web/test-results/visual/b8-final-*.png`

**Interfaces:**
- Produces: visual evidence for race presets, mixed appearance, active panel, space, social scenes and reduced motion.

- [ ] **Step 1: Add final visual matrix**

Append this concrete Playwright coverage; reuse existing social-scene tests for bar/government images:

```ts
test('final appearance matrix covers independent race presets', async ({ page }) => {
  for (const race of ['human', 'ksi', 'morn', 'kovanye']) {
    await page.goto(prototype)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { frame: raceId, motion: raceId },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.screenshot({ path: `test-results/visual/b8-final-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-final-${race}-space.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'ksi', motion: 'kovanye' },
    paletteSettings: { space: 'morn', planet: 'morn' },
  }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await page.screenshot({ path: 'test-results/visual/b8-final-mixed-active.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => { (window as any).closeBuilding(); (window as any).openBuilding('settings') })
  await page.screenshot({ path: 'test-results/visual/b8-final-settings.png', fullPage: true, animations: 'disabled' })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await page.screenshot({ path: 'test-results/visual/b8-final-reduced.png', fullPage: true, animations: 'disabled' })
})
```

- [ ] **Step 2: Run and inspect images**

```bash
npx playwright test e2e/b8-material-hud.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-race-bartenders.spec.ts e2e/b8-race-government.spec.ts
```

Inspect every final city/space image, mixed preset, active frame and representative bar/government images. Check text readability, complete ornament, no small-label frames, no clipping, no unexpected scroll and unchanged NPC placement.

- [ ] **Step 3: Run full verification**

```bash
node --test prototypes/tests/*.test.cjs
npm run test:e2e
git diff --check
```

Expected: all tests PASS and no whitespace errors. Record actual counts.

- [ ] **Step 4: Commit final coverage**

```bash
git add ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Verify complete B8 appearance matrix"
```
