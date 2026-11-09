# B8 Scene Depth and Lighting Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить B8 материальность, глубину и согласованное освещение без изменения компоновки, hitbox и игровой логики.

**Architecture:** Общие `sceneTokens` из `b8-ui-config.cjs` попадают в каждую палитру через `b8-palette.cjs`. Канонический HTML использует их в декоративных CSS/SVG-слоях; `b8-space-renderer.cjs` сохраняет интерактивную оболочку и добавляет только визуальные детали кораблей.

**Tech Stack:** автономный HTML/CSS/SVG/vanilla JS, Node `node:test`, Playwright, существующий Vite.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новые макеты и сторонние пакеты не создавать.
- Не менять игровые правила, Save Format v1, сеть, corelib, `FlightSession`, render contract, размеры контролов, DOM-порядок интерактивных элементов и hitbox.
- `content.spaceObjects`, координаты, `data-space-target`, подписи, target brackets, NPC placement и editor overrides сохраняются.
- Декоративные слои имеют `pointer-events: none`; новых постоянных декоративных циклов нет.
- Земля и звёзды остаются нейтральными; корабли используют семантические материалы палитры.
- Независимые palette/frame/motion и reduced motion продолжают работать. Статические тени и свет не отключаются вместе с анимацией.
- Все новые визуальные параметры находятся в центральном каталоге; после проверок не оставлять самостоятельно запущенный dev-server.

---

### Task 1: Центральные scene tokens и материалы NPC-кораблей

**Files:**
- Modify: `ui-web/prototypes/b8-ui-config.cjs`
- Modify: `ui-web/prototypes/b8-palette.cjs`
- Modify: `ui-web/prototypes/b8-space-renderer.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`
- Test: `ui-web/prototypes/tests/b8-palette.test.cjs`
- Test: `ui-web/prototypes/tests/b8-space-renderer.test.cjs`

**Interfaces:**
- Produces: `config.sceneTokens: Readonly<Record<string,string>>`.
- Produces: `PALETTES[id]` containing every scene token.
- Consumes: existing `renderObject(object,text)` and stable SVG object shells.

- [ ] **Step 1: Write failing token and renderer tests**

Append to `b8-ui-config.test.cjs`:

```js
test('scene depth tokens are complete and palette driven', () => {
  for (const token of [
    '--scene-city-haze', '--scene-city-vignette', '--scene-social-vignette',
    '--scene-social-actor-filter', '--scene-social-layer-filter',
    '--scene-star-dim', '--scene-star-bright', '--scene-planet-ocean-light',
    '--scene-planet-ocean-mid', '--scene-planet-ocean-dark', '--scene-planet-land',
    '--scene-planet-atmosphere', '--scene-planet-cloud', '--scene-planet-night',
    '--scene-planet-city-light', '--scene-ship-highlight', '--scene-ship-seam',
    '--scene-ship-engine', '--scene-ship-shadow',
  ]) assert.equal(typeof config.sceneTokens[token], 'string', token)
  assert.match(config.sceneTokens['--scene-ship-highlight'], /var\(--ink\)/)
  assert.match(config.sceneTokens['--scene-ship-engine'], /var\(--accent-strong\)/)
})
```

Append to `b8-palette.test.cjs`:

```js
test('every effective palette inherits scene depth tokens', () => {
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--scene-ship-highlight'], require('../b8-ui-config.cjs').sceneTokens['--scene-ship-highlight'], id)
    assert.equal(palette['--scene-social-vignette'], require('../b8-ui-config.cjs').sceneTokens['--scene-social-vignette'], id)
  }
})
```

Append to `b8-space-renderer.test.cjs`:

```js
test('NPC ships add decorative depth without replacing semantic hulls or hit areas', () => {
  for (const object of config.content.spaceObjects.filter(item => item.type !== 'planet')) {
    const svg = renderObject(object, config.text)
    assert.match(svg, /class="space-ship-detail"/)
    assert.match(svg, /var\(--scene-ship-seam\)/)
    assert.match(svg, /var\(--space-ship-hull\)/)
    assert.match(svg, /fill="transparent"/)
    assert.match(svg, new RegExp(`transform="translate\\(${object.position.x} ${object.position.y}\\)"`))
  }
})
```

- [ ] **Step 2: Run tests to verify RED**

Run from `ui-web`:

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-palette.test.cjs prototypes/tests/b8-space-renderer.test.cjs
```

Expected: FAIL because `sceneTokens` and `.space-ship-detail` are absent.

- [ ] **Step 3: Add the complete scene token catalog and palette wiring**

Add beside `spaceTokens` in `b8-ui-config.cjs`:

```js
sceneTokens: Object.freeze({
  '--scene-city-haze': 'linear-gradient(180deg,rgb(var(--accent-rgb)/.025),transparent 38%,rgb(0 0 0/.16))',
  '--scene-city-vignette': 'radial-gradient(ellipse at 52% 42%,transparent 48%,rgb(0 0 0/.24) 100%)',
  '--scene-social-vignette': 'radial-gradient(ellipse at 50% 42%,transparent 46%,rgb(0 0 0/.28) 100%)',
  '--scene-social-actor-filter': 'saturate(.94) contrast(1.055) brightness(.96) drop-shadow(0 9px 6px rgb(0 0 0/.46))',
  '--scene-social-layer-filter': 'saturate(.98) contrast(1.025)',
  '--scene-star-dim': '#8295A8',
  '--scene-star-bright': '#E4EEF8',
  '--scene-planet-ocean-light': '#86AAA6',
  '--scene-planet-ocean-mid': '#355F63',
  '--scene-planet-ocean-dark': '#071C25',
  '--scene-planet-land': '#718B78',
  '--scene-planet-atmosphere': '#A5D4D5',
  '--scene-planet-cloud': '#D8E4E2',
  '--scene-planet-night': '#02070C',
  '--scene-planet-city-light': '#D9BD77',
  '--scene-ship-highlight': 'color-mix(in srgb,var(--ink) 92%,var(--accent))',
  '--scene-ship-seam': 'color-mix(in srgb,var(--bg) 55%,var(--muted))',
  '--scene-ship-engine': 'var(--accent-strong)',
  '--scene-ship-shadow': 'rgb(0 0 0/.48)',
}),
```

Spread `...config.sceneTokens` between `spaceTokens` and `hudTokens` in `PALETTES` inside `b8-palette.cjs`.

- [ ] **Step 4: Add decorative seams and engine light to both NPC ship types**

Keep every existing shell, hit rect, hull path, bracket, label and coordinate. In `renderTrader`, immediately after the existing glass rect, add:

```html
<path class="space-ship-detail" d="M-39 0H43M-17-10L2 0-17 10M31-10L45 0 31 10" fill="none" stroke="var(--scene-ship-seam)" stroke-width="1"/><path class="space-ship-detail" d="M-48-5L-22-11H27" fill="none" stroke="var(--scene-ship-highlight)" stroke-opacity=".52" stroke-width="1.2"/><circle class="space-ship-detail" cx="-54" cy="0" r="3" fill="var(--scene-ship-engine)" opacity=".72"/>
```

In `renderPatrol`, immediately after the second shadow path, add:

```html
<path class="space-ship-detail" d="M-25 0H31M-5-7L9 0-5 7" fill="none" stroke="var(--scene-ship-seam)" stroke-width="1"/><path class="space-ship-detail" d="M-30-3L-10-7H16" fill="none" stroke="var(--scene-ship-highlight)" stroke-opacity=".5"/><circle class="space-ship-detail" cx="-36" cy="0" r="2.4" fill="var(--scene-ship-engine)" opacity=".72"/>
```

Do not remove the existing `var(--space-ship-hull)` fills or transparent hit rectangles.

- [ ] **Step 5: Run focused and all unit tests**

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-palette.test.cjs prototypes/tests/b8-space-renderer.test.cjs
node --test prototypes/tests/*.test.cjs
```

Expected: all PASS.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/b8-ui-config.cjs ui-web/prototypes/b8-palette.cjs ui-web/prototypes/b8-space-renderer.cjs ui-web/prototypes/tests/b8-ui-config.test.cjs ui-web/prototypes/tests/b8-palette.test.cjs ui-web/prototypes/tests/b8-space-renderer.test.cjs
git commit -m "Add shared B8 scene depth materials"
```

---

### Task 2: Свет и глубина космоса, города и социальных сцен

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html`
- Create: `ui-web/e2e/b8-scene-depth.spec.ts`

**Interfaces:**
- Consumes: every `sceneTokens` custom property from Task 1.
- Produces: non-interactive `.space-depth-haze`, `.planet-atmosphere`, `.planet-clouds`, `.social-stage::after` and token-driven material CSS.

- [ ] **Step 1: Write failing browser coverage**

Create `b8-scene-depth.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('space depth is decorative and existing targets remain usable', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).enterSpace())
  await expect(page.locator('.space-depth-haze')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.planet-atmosphere')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.planet-clouds')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.player-flight-ship')).toHaveAttribute('filter', 'url(#flight-depth)')
  await page.locator('[data-space-target="meridian"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
  await page.locator('[data-utility="weapons"]').click()
  await page.locator('[data-weapon="nose"]').click()
  await page.locator('[data-space-target="warden"]').click()
  await expect(page.locator('#target-weapons-warden')).toHaveText('1')
})

test('social grading stays below hotspots and preserves dialogue actions', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-npc-sprite').first()).toHaveCSS('filter', /drop-shadow/)
  const decoration = await page.locator('.social-stage').evaluate(element => ({
    events: getComputedStyle(element, '::after').pointerEvents,
    z: getComputedStyle(element, '::after').zIndex,
  }))
  expect(decoration.events).toBe('none')
  expect(Number(decoration.z)).toBeLessThan(60)
  await page.locator('[data-social-action="hear-vega"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сигнал над Вегой')
  await expect(page.locator('.social-hotspot').first()).toHaveCSS('z-index', '60')
})

test('city atmosphere does not intercept building controls', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.city-shade')).toHaveCSS('pointer-events', 'none')
  await page.locator('[data-building="equipment"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('.equipment-grid')).toBeVisible()
})
```

- [ ] **Step 2: Run browser tests to verify RED**

```bash
npx playwright test e2e/b8-scene-depth.spec.ts
```

Expected: FAIL because the new decorative layers and filter are absent.

- [ ] **Step 3: Apply token-driven city and social CSS**

Append a dedicated style block after the existing material CSS:

```css
.city-shade{background:var(--scene-city-haze),var(--scene-city-vignette);pointer-events:none}
.social-art,.social-scene-layer{filter:var(--scene-social-layer-filter)}
.social-npc-sprite{filter:var(--scene-social-actor-filter)}
.social-stage::after{position:absolute;z-index:50;inset:0;background:var(--scene-social-vignette);content:"";pointer-events:none}
```

Keep static grading and contact shadows in every motion mode. Do not change hotspot or dialogue z-index.

- [ ] **Step 4: Add the static space depth definitions**

Inside the existing space SVG `<defs>`, add:

```html
<radialGradient id="space-depth-nebula" cx="28%" cy="62%" r="72%"><stop offset="0" stop-color="var(--space-haze-secondary)" stop-opacity=".34"/><stop offset=".48" stop-color="var(--space-haze-primary)" stop-opacity=".12"/><stop offset="1" stop-color="var(--space-bg)" stop-opacity="0"/></radialGradient>
<linearGradient id="flight-polish" x1="0" y1="0" x2=".85" y2="1"><stop offset="0" stop-color="var(--scene-ship-highlight)"/><stop offset=".22" stop-color="var(--space-metal-light)"/><stop offset=".52" stop-color="var(--space-metal-mid)"/><stop offset=".76" stop-color="var(--space-ship-hull)"/><stop offset="1" stop-color="var(--space-metal-dark)"/></linearGradient>
<filter id="flight-depth" x="-40%" y="-60%" width="190%" height="220%"><feDropShadow dx="0" dy="8" stdDeviation="7" flood-color="var(--scene-ship-shadow)" flood-opacity="1"/></filter>
<filter id="planet-glow" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="7"/></filter>
```

In the existing `space-stars` pattern, use `var(--scene-star-bright)` for the first and third circles and `var(--scene-star-dim)` for the remaining circles. Preserve all circle coordinates and opacity values.

Add a non-interactive background rect after the existing haze rect:

```html
<rect class="space-depth-haze" width="1400" height="700" fill="url(#space-depth-nebula)" pointer-events="none"/>
```

- [ ] **Step 5: Deepen Earth without changing its target shell**

Keep the existing Earth circle, land and night gradient as the fallback. Add inside the existing clipped Earth group after the land paths:

```html
<g class="planet-clouds" fill="none" stroke="var(--scene-planet-cloud)" stroke-linecap="round" pointer-events="none">
  <path d="M927 126Q1010 83 1094 112T1272 100" stroke-opacity=".2" stroke-width="19"/>
  <path d="M945 235Q1024 197 1090 222T1250 209" stroke-opacity=".16" stroke-width="25"/>
  <path d="M1000 304Q1082 270 1172 296" stroke-opacity=".13" stroke-width="16"/>
</g>
<g class="planet-city-lights" fill="var(--scene-planet-city-light)" opacity=".48" pointer-events="none"><circle cx="1190" cy="180" r="1.3"/><circle cx="1204" cy="194" r="1"/><circle cx="1176" cy="211" r="1.2"/><circle cx="1220" cy="224" r=".9"/><circle cx="1156" cy="245" r="1.1"/></g>
```

Add behind the existing ocean circle:

```html
<circle class="planet-atmosphere" cx="1115" cy="185" r="209" fill="none" stroke="var(--scene-planet-atmosphere)" stroke-opacity=".24" stroke-width="10" filter="url(#planet-glow)" pointer-events="none"/>
```

Change only the ocean gradient stops to the neutral tokens `--scene-planet-ocean-light`, `--scene-planet-ocean-mid`, `--scene-planet-ocean-dark`, retaining four stops and the existing Earth night overlay. Change the existing clipped land group fill from `#81967a` to `var(--scene-planet-land)` without moving its paths.

- [ ] **Step 6: Polish the player ship inside its existing silhouette**

On `.player-flight-ship`, set `filter="url(#flight-depth)"`. Change only the main hull fill from `url(#flight-metal)` to `url(#flight-polish)`. Immediately after the existing glass ellipse add:

```html
<path class="space-ship-detail" d="M-48 0L-14-10 31-5 58 0 31 5-14 10ZM-17-17L4-43M-17 17L4 43M31-5L52-25M31 5L52 25" fill="none" stroke="var(--scene-ship-seam)" stroke-width="1.2" pointer-events="none"/>
<path class="space-ship-detail" d="M-55-3L-20-15 34-10 62-25" fill="none" stroke="var(--scene-ship-highlight)" stroke-opacity=".62" stroke-width="1.5" pointer-events="none"/>
<ellipse class="space-ship-detail" cx="-55" cy="0" rx="8" ry="13" fill="var(--scene-ship-engine)" opacity=".16" filter="url(#space-glow)" pointer-events="none"/>
```

Do not move the parent `transform="translate(665 485) rotate(-17)"`, target reticle, weapon layers or any HUD node.

- [ ] **Step 7: Run focused interaction suites**

```bash
npx playwright test e2e/b8-scene-depth.spec.ts e2e/b8-space-catalog.spec.ts e2e/b8-space-theme.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-editor-placement-grid.spec.ts e2e/b8-building-toggle.spec.ts
```

Expected: all PASS; selection, weapons, labels, editor placement and building bindings remain intact.

- [ ] **Step 8: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-scene-depth.spec.ts
git commit -m "Add B8 scene lighting and material depth"
```

---

### Task 3: Визуальная матрица и полный регресс

**Files:**
- Modify: `ui-web/e2e/b8-scene-depth.spec.ts`
- Inspect: `ui-web/test-results/visual/b8-depth-*.png`

**Interfaces:**
- Produces: visual evidence for city/space/bar/government, Human/Ksi, mixed appearance and responsive layouts.

- [ ] **Step 1: Add the final visual matrix**

Append:

```ts
test('scene depth visual matrix covers races panels and responsive layouts', async ({ page }) => {
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { frame: raceId, motion: raceId },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-space.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => { (window as any).landOnEarth(); (window as any).openBuilding('bar') })
    await page.waitForFunction(() => [...document.querySelectorAll('.social-stage img')].every(image => (image as HTMLImageElement).complete))
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-bar.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => { (window as any).closeBuilding(); (window as any).openBuilding('archive') })
    await page.waitForFunction(() => [...document.querySelectorAll('.social-stage img')].every(image => (image as HTMLImageElement).complete))
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-government.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'ksi', motion: 'kovanye' },
    paletteSettings: { space: 'morn', planet: 'morn' },
  }))
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-depth-mixed-space.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 1024, height: 768 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-depth-space-1024.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('bar'))
  await page.screenshot({ path: 'test-results/visual/b8-depth-bar-390.png', fullPage: true, animations: 'disabled' })
})
```

- [ ] **Step 2: Run the matrix and inspect every image**

```bash
npx playwright test e2e/b8-scene-depth.spec.ts --grep "visual matrix"
```

Inspect all eleven images. Verify neutral Earth/stars, readable labels, intact ship silhouettes, no decorative layer above text, no NPC clipping, no new page scroll, no geometry changes and preserved race colors. If an effect is too strong, adjust only its scene token and rerun the matrix.

- [ ] **Step 3: Run full verification**

```bash
node --test prototypes/tests/*.test.cjs
npm run test:e2e
git diff --check
```

Expected: all tests PASS and no whitespace errors. Record actual counts.

- [ ] **Step 4: Commit final coverage**

```bash
git add ui-web/e2e/b8-scene-depth.spec.ts
git commit -m "Verify B8 scene depth visual matrix"
```
