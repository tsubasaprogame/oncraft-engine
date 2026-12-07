# B8 NPC Placement and Material Pass Two Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Зафиксировать визуально принятые места NPC на сетке 10 px и продолжить дорогой визуальный проход B8 различимыми расовыми материалами и рельефом крупных модулей.

**Architecture:** Социальные сцены сохраняют процентные координаты, но default-позиции задаются через одну reference-сетку 1038 × 518 с шагом 10 px. Материалы добавляются отдельной картой `hudMaterials` в центральной конфигурации и накладываются поверх уже работающих `hudTokens`; DOM, hitbox и игровые обработчики не меняются.

**Tech Stack:** автономный HTML/CSS/vanilla JS, Node `node:test`, Playwright, существующий Vite dev-server.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новые макеты не создавать.
- Не менять игровые правила, сохранения, сетевой обмен, corelib, `FlightSession` или render contract.
- Не менять порядок utility-кнопок, их размеры 34 × 34 px, шаг 40 px, editor hitbox или существующие override-ключи NPC.
- Сидячие NPC остаются на стульях; бармен и стоячие представители правительства остаются за передней мебелью.
- Все новые цвета, фактуры и состояния задаются в `b8-ui-config.cjs`, а не локальными цветами в HTML.
- Декоративные pseudo-elements имеют `pointer-events: none`; `prefers-reduced-motion` сохраняется.
- После ручной проверки не оставлять запущенный dev-server.

---

### Task 1: Канонические позиции NPC на сетке 10 px

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:1099-1104,1228-1234`
- Test: `ui-web/e2e/b8-layered-social-scenes.spec.ts`

**Interfaces:**
- Produces: `socialGridPoint(x: number, y: number): {x:number,y:number}` для reference-сцены 1038 × 518.
- Produces: координаты бармена `(450,90)`, Тирка `(200,150)`, Дорса `(710,140)`; правительства `(100,60)`, `(350,100)`, `(790,60)`, `(590,100)`.
- Consumes: существующие `governmentPlaces`, `socialScenes.bar.npcs`, `positionOverrides`.

- [ ] **Step 1: Write the failing browser test**

Append to `b8-layered-social-scenes.spec.ts`:

```ts
test('default NPC anchors match the visual 10px reference grid', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0 })
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  const bar = await page.locator('.social-stage').boundingBox()
  expect([Math.round(bar!.width), Math.round(bar!.height)]).toEqual([1038, 518])
  const expectedBar = { tirk: [200, 150], barkeeper: [450, 90], dors: [710, 140] }
  for (const [id, [x, y]] of Object.entries(expectedBar)) {
    const point = await page.locator(`[data-social-npc="${id}"]`).evaluate((element, bounds) => ({
      x: parseFloat((element as HTMLElement).style.left) * bounds.width / 100,
      y: parseFloat((element as HTMLElement).style.top) * bounds.height / 100,
    }), bar)
    expect(point.x).toBeCloseTo(x, 0)
    expect(point.y).toBeCloseTo(y, 0)
  }
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  const expectedGovernment = { 'standing-left': [100, 60], 'seated-left': [350, 100] }
  for (const [placement, [x, y]] of Object.entries(expectedGovernment)) {
    const point = await page.locator(`[data-placement="${placement}"]`).evaluate((element, bounds) => ({
      x: parseFloat((element as HTMLElement).style.left) * bounds.width / 100,
      y: parseFloat((element as HTMLElement).style.top) * bounds.height / 100,
    }), bar)
    expect(point.x).toBeCloseTo(x, 0)
    expect(point.y).toBeCloseTo(y, 0)
  }
})
```

- [ ] **Step 2: Run test to verify it fails**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-layered-social-scenes.spec.ts --grep "10px reference"
```

Expected: FAIL because current fractional percentages are not canonical grid coordinates.

- [ ] **Step 3: Add the reference-grid mapper and canonical positions**

Insert before `governmentPlaces`:

```js
const socialGridReference={width:1038,height:518};
function socialGridPoint(x,y){
 if(x%10||y%10)throw new Error('NPC position must use the 10px placement grid');
 return {x:x/socialGridReference.width*100,y:y/socialGridReference.height*100};
}
```

Use `...socialGridPoint(100,60)`, `...socialGridPoint(350,100)`, `...socialGridPoint(790,60)` and `...socialGridPoint(590,100)` in the four `governmentPlaces` entries, retaining `placement`, `pose`, `w` and `h`. Use `...socialGridPoint(200,150)`, `...socialGridPoint(450,90)` and `...socialGridPoint(710,140)` for Tirk, barkeeper and Dors respectively, retaining every other NPC field.

- [ ] **Step 4: Run focused social checks and inspect the four places**

```bash
npx playwright test e2e/b8-layered-social-scenes.spec.ts e2e/b8-race-bartenders.spec.ts e2e/b8-race-government.spec.ts
```

Expected: 18 tests PASS. Inspect `b8-layered-bar-1440.png`, both government screenshots and all race screenshots; no floating seated NPC or missing bartender is allowed.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts
git commit -m "Align B8 NPC defaults to fine placement grid"
```

---

### Task 2: Расовые материалы через центральные tokens

**Files:**
- Modify: `ui-web/prototypes/b8-ui-config.cjs:55-63`
- Modify: `ui-web/prototypes/b8-palette.cjs:11-16`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`

**Interfaces:**
- Produces: `B8UIConfig.hudMaterials: Readonly<Record<string,Readonly<Record<string,string>>>>`.
- Produces tokens `--hud-texture`, `--hud-rim`, `--hud-corner-radius` for every palette.
- Consumes: existing `B8Palette.PALETTES` composition and `applyPalette`.

- [ ] **Step 1: Write the failing unit test**

Append to `b8-ui-config.test.cjs`:

```js
test('each race has a distinct central HUD material without changing shared geometry', () => {
  const { PALETTES } = require('../b8-palette.cjs')
  const signatures = new Set()
  for (const id of Object.keys(config.palettes)) {
    const material = config.hudMaterials[id]
    assert.ok(material, id)
    for (const token of ['--hud-texture', '--hud-rim', '--hud-corner-radius']) {
      assert.equal(typeof material[token], 'string', `${id}:${token}`)
      assert.equal(PALETTES[id][token], material[token], `${id}:${token}`)
    }
    signatures.add(`${material['--hud-texture']}|${material['--hud-rim']}`)
  }
  assert.equal(signatures.size, Object.keys(config.palettes).length)
})
```

- [ ] **Step 2: Run test to verify it fails**

```bash
node --test prototypes/tests/b8-ui-config.test.cjs
```

Expected: FAIL because `config.hudMaterials` is undefined.

- [ ] **Step 3: Add the material catalogue**

Add after `hudTokens`:

```js
hudMaterials: Object.freeze({
  human: Object.freeze({
    '--hud-texture': 'repeating-linear-gradient(0deg,rgb(255 255 255/.018) 0 1px,transparent 1px 3px)',
    '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 42%,var(--muted))',
    '--hud-corner-radius': '4px',
  }),
  reglane: Object.freeze({
    '--hud-texture': 'radial-gradient(circle at 18% 0,rgb(var(--accent-rgb)/.12),transparent 42%),repeating-linear-gradient(135deg,rgb(255 255 255/.018) 0 2px,transparent 2px 5px)',
    '--hud-rim': 'color-mix(in srgb,var(--accent) 64%,var(--ink))',
    '--hud-corner-radius': '6px',
  }),
  ksi: Object.freeze({
    '--hud-texture': 'radial-gradient(ellipse at 50% 0,rgb(var(--accent-rgb)/.14),transparent 58%),repeating-linear-gradient(60deg,transparent 0 11px,rgb(var(--accent-rgb)/.035) 12px 13px)',
    '--hud-rim': 'color-mix(in srgb,var(--accent) 58%,var(--panel-raised))',
    '--hud-corner-radius': '10px 3px',
  }),
  morn: Object.freeze({
    '--hud-texture': 'linear-gradient(115deg,rgb(255 255 255/.055),transparent 32%,rgb(var(--accent-rgb)/.05) 66%,transparent)',
    '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 68%,var(--ink))',
    '--hud-corner-radius': '7px',
  }),
  tikhie: Object.freeze({
    '--hud-texture': 'repeating-linear-gradient(90deg,rgb(255 255 255/.014) 0 1px,transparent 1px 4px),linear-gradient(180deg,rgb(var(--accent-rgb)/.045),transparent)',
    '--hud-rim': 'color-mix(in srgb,var(--accent) 48%,var(--muted))',
    '--hud-corner-radius': '3px',
  }),
  kovanye: Object.freeze({
    '--hud-texture': 'repeating-linear-gradient(135deg,rgb(0 0 0/.07) 0 3px,transparent 3px 7px),radial-gradient(circle at 50% 0,rgb(var(--accent-rgb)/.09),transparent 58%)',
    '--hud-rim': 'color-mix(in srgb,var(--accent) 52%,var(--muted))',
    '--hud-corner-radius': '2px',
  }),
  'classic-green': Object.freeze({
    '--hud-texture': 'repeating-linear-gradient(0deg,rgb(var(--accent-rgb)/.025) 0 1px,transparent 1px 4px)',
    '--hud-rim': 'color-mix(in srgb,var(--accent) 45%,var(--muted))',
    '--hud-corner-radius': '4px',
  }),
}),
```

Change palette composition to:

```js
Object.freeze({
  ...palette.tokens,
  ...config.spaceTokens,
  ...config.hudTokens,
  ...config.hudMaterials[id],
}),
```

- [ ] **Step 4: Run unit tests**

```bash
node --test prototypes/tests/*.test.cjs
```

Expected: all prototype unit tests PASS; existing shared `hudTokens` assertions remain unchanged.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-ui-config.cjs ui-web/prototypes/b8-palette.cjs ui-web/prototypes/tests/b8-ui-config.test.cjs
git commit -m "Add central race materials to B8 HUD"
```

---

### Task 3: Второй рельефный проход и визуальная приёмка

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:367-397`
- Test: `ui-web/e2e/b8-material-hud.spec.ts`

**Interfaces:**
- Consumes: `--hud-texture`, `--hud-rim`, `--hud-corner-radius` from `B8Palette.PALETTES`.
- Produces: non-interactive `::after` bevel on the three existing dock modules and selected-state emphasis through existing `.active` controls.

- [ ] **Step 1: Write the failing browser test**

Append to `b8-material-hud.spec.ts`:

```ts
test('race materials reach large modules without intercepting controls', async ({ page }) => {
  const signatures = new Set<string>()
  for (const race of ['human', 'ksi', 'morn', 'kovanye']) {
    await page.goto(`${prototype}?race=${race}`)
    const module = page.locator('[data-hud-module="context"]')
    const style = await module.evaluate(element => ({
      image: getComputedStyle(element).backgroundImage,
      rim: getComputedStyle(element).borderTopColor,
      radius: getComputedStyle(element).borderTopLeftRadius,
      afterEvents: getComputedStyle(element, '::after').pointerEvents,
    }))
    expect(style.image).not.toBe('none')
    expect(style.afterEvents).toBe('none')
    signatures.add(`${style.image}|${style.rim}|${style.radius}`)
    await page.screenshot({ path: `test-results/visual/b8-material-v2-${race}.png`, fullPage: true, animations: 'disabled' })
  }
  expect(signatures.size).toBe(4)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('[data-utility="journal"]')).toHaveClass(/active/)
  await expect(page.locator('[data-hud-module="context"]')).toHaveClass(/hud-module-active/)
})
```

- [ ] **Step 2: Run test to verify it fails**

```bash
npx playwright test e2e/b8-material-hud.spec.ts --grep "race materials"
```

Expected: FAIL because the active module class and material `::after` layer are absent.

- [ ] **Step 3: Apply materials and active-module state**

Change the large-module CSS to use:

```css
.city-bottom>[data-hud-module]{border-color:var(--hud-rim);border-radius:var(--hud-corner-radius);background-image:var(--hud-texture),var(--hud-surface)}
.city-bottom>[data-hud-module]::after{position:absolute;inset:1px;border-top:1px solid var(--hud-inset);border-radius:inherit;background:linear-gradient(105deg,rgb(255 255 255/.035),transparent 24%,transparent 76%,rgb(0 0 0/.08));content:"";pointer-events:none}
.city-bottom>[data-hud-module].hud-module-active{border-color:var(--accent);box-shadow:var(--hud-shadow),0 0 18px rgb(var(--accent-rgb)/.12),inset 0 1px 0 var(--hud-edge-light),inset 0 0 0 1px var(--hud-edge-dark)}
.popover{border-color:var(--hud-rim);border-radius:var(--hud-corner-radius);background-image:var(--hud-surface)}
```

After the existing active toggles in `openBuilding(id)`, add:

```js
document.querySelectorAll('.city-bottom>[data-hud-module]').forEach(module=>{
 module.classList.toggle('hud-module-active',Boolean(module.querySelector('.active')));
});
```

Call the same update with no active panel from `closeBuilding()` after existing classes are cleared. Factor this as `syncHudModuleState()` if needed to avoid duplication; do not create a second panel-open state.

- [ ] **Step 4: Run material and interaction tests**

```bash
npx playwright test e2e/b8-material-hud.spec.ts e2e/b8-hud-layout-editor.spec.ts e2e/b8-palette-panels.spec.ts e2e/b8-utility-panels.spec.ts
```

Expected: all selected tests PASS; utility geometry remains 34 × 34 with 40 px pitch.

- [ ] **Step 5: Inspect the complete visual matrix**

Inspect city and space for human/Ksi plus material-v2 screenshots for Morn and Kovanye, and the bar/government scenes. The material must be visible on the large contours, text must remain readable, and no new frame may appear around each small label.

- [ ] **Step 6: Run the full regression and commit**

```bash
node --test prototypes/tests/*.test.cjs
npm run test:e2e
git diff --check
```

Expected: all tests PASS and no whitespace errors. Stop test processes, then:

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Deepen B8 race materials and module states"
```
