# Kovanye Forged Material Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Дать preset `kovanye` в каноническом B8 многослойный статичный кованый материал и цельные WebGL-эффекты нагрева, удара, движения по connector и остывания без изменения остальных рас и игровых контрактов.

**Architecture:** CSS tokens и существующие pseudo-elements формируют сталь, латунную кромку, канавки и крепления. Существующий региональный WebGL2 renderer получает отдельный `vec4`-путь только для effect `5`; остальные effects идут по прежнему скалярному пути. Существующие DOM-события лишь передают pointer, hover и timestamp импульса, а вся динамическая световая choreography Кованых рассчитывается в GLSL.

**Tech Stack:** HTML/CSS, vanilla JavaScript CJS/UMD, WebGL2 GLSL 300 es, Node `node:test`, Playwright, Vitest, Git.

## Global Constraints

- Рабочий корень: `oncraft-master-consolidate`; все команды запускаются из `ui-web`, если не указано иное.
- Визуальный источник только `prototypes/city-command-center-v8.html`; новых макетов не создавать.
- Изменяется только материал/эффект `kovanye`; остальные race CSS и scalar GLSL-материалы не переписывать.
- Технический id остаётся `kovanye`; отображаемое имя «Руны» в этой задаче не вводить.
- CEGUI и другие UI-библиотеки, сетевые ассеты и новые runtime-зависимости не подключать.
- Не менять DOM-порядок, layout, hitbox, координаты NPC, редактор, игровые команды, corelib, `FlightSession`, Save Format v1 и versioned render contract.
- Не использовать subagents. Каждая задача выполняется inline через failing test → minimal implementation → passing test → commit.
- Нет полноэкранного bloom, дополнительного framebuffer, постоянной тряски, вспышек чаще 3 Гц или искажения текста.
- `raceAnimation=false`, reduced-motion и отсутствие WebGL оставляют полноценный статичный CSS-материал.
- Временные dev-серверы перед завершением остановить; merge и push не выполнять.

---

### Task 1: Статичный многослойный кованый preset

**Files:**
- Modify: `prototypes/b8-ui-config.cjs:76-83,125-132`
- Modify: `prototypes/city-command-center-v8.html:377-420`
- Test: `prototypes/tests/b8-ui-config.test.cjs`
- Test: `e2e/b8-material-hud.spec.ts`

**Interfaces:**
- Consumes: существующие `B8UIConfig.hudTokens`, `hudMaterials`, `B8Appearance.applyAppearance(...)`.
- Produces: RGB tokens `--hud-steel-rgb`, `--hud-brass-rgb`, `--hud-recess-rgb`; статичные слои Кованых, используемые позже WebGL-адаптером.

- [ ] **Step 1: Write the failing configuration test**

Добавить в `prototypes/tests/b8-ui-config.test.cjs`:

```js
test('kovanye exposes distinct steel brass and recessed static material roles', () => {
  const material = config.hudMaterials.kovanye
  for (const token of ['--hud-steel-rgb', '--hud-brass-rgb', '--hud-recess-rgb']) {
    assert.equal(typeof config.hudTokens[token], 'string', token)
    assert.match(material[token], /^\d+ \d+ \d+$/, token)
  }
  assert.match(material['--hud-rim'], /hud-brass-rgb/)
  assert.match(material['--hud-inner-rim'], /hud-brass-rgb/)
  assert.match(material['--hud-bevel'], /hud-steel-rgb/)
  assert.notEqual(material['--hud-texture'], config.hudMaterials.human['--hud-texture'])
})
```

- [ ] **Step 2: Run the test and verify RED**

Run: `node --test prototypes/tests/b8-ui-config.test.cjs`

Expected: FAIL, потому что `config.hudTokens['--hud-steel-rgb']` и overrides Кованых ещё отсутствуют.

- [ ] **Step 3: Add shared material roles and Kovanye-only static layers**

В `hudTokens` добавить безопасные defaults для смешанных presets:

```js
'--hud-steel-rgb': '72 78 84',
'--hud-brass-rgb': '154 116 70',
'--hud-recess-rgb': '5 7 9',
```

Заменить `hudMaterials.kovanye` на:

```js
kovanye: Object.freeze({
  '--hud-steel-rgb': '47 51 56',
  '--hud-brass-rgb': '164 119 66',
  '--hud-recess-rgb': '5 5 6',
  '--hud-edge-dark': 'rgb(var(--hud-recess-rgb)/.94)',
  '--hud-edge-light': 'rgb(var(--hud-steel-rgb)/.9)',
  '--hud-inset': 'rgb(var(--hud-brass-rgb)/.3)',
  '--hud-texture': 'repeating-linear-gradient(97deg,rgb(255 255 255/.012) 0 1px,transparent 1px 4px),radial-gradient(ellipse at 50% 0,rgb(var(--hud-steel-rgb)/.2),transparent 62%),linear-gradient(180deg,rgb(var(--hud-recess-rgb)/.08),rgb(var(--hud-recess-rgb)/.34))',
  '--hud-rim': 'rgb(var(--hud-brass-rgb)/.68)',
  '--hud-corner-radius': '2px',
  '--hud-inner-rim': 'rgb(var(--hud-brass-rgb)/.42)',
  '--hud-bevel': 'linear-gradient(180deg,rgb(var(--hud-steel-rgb)/.32),transparent 18%,transparent 72%,rgb(var(--hud-recess-rgb)/.52)),linear-gradient(90deg,rgb(255 255 255/.035),transparent 12%,transparent 88%,rgb(0 0 0/.32))',
  '--hud-ornament': 'radial-gradient(circle at 6px 6px,rgb(var(--hud-brass-rgb)/.9) 0 1px,rgb(var(--hud-recess-rgb)/.95) 1.4px 2.6px,rgb(var(--hud-steel-rgb)/.55) 2.8px 3.2px,transparent 3.5px),radial-gradient(circle at calc(100% - 6px) 6px,rgb(var(--hud-brass-rgb)/.9) 0 1px,rgb(var(--hud-recess-rgb)/.95) 1.4px 2.6px,rgb(var(--hud-steel-rgb)/.55) 2.8px 3.2px,transparent 3.5px),linear-gradient(45deg,transparent 44%,rgb(var(--hud-brass-rgb)/.62) 45% 49%,rgb(var(--hud-recess-rgb)/.8) 50% 54%,transparent 55%) left bottom/15px 15px no-repeat,linear-gradient(135deg,transparent 44%,rgb(var(--hud-brass-rgb)/.62) 45% 49%,rgb(var(--hud-recess-rgb)/.8) 50% 54%,transparent 55%) right bottom/15px 15px no-repeat',
}),
```

В CSS B8 после общих правил `.popover` добавить только frame-scoped усиление:

```css
[data-hud-frame="kovanye"] .city-bottom,
[data-hud-frame="kovanye"] .city-bottom>[data-hud-module],
[data-hud-frame="kovanye"] .city-dock,
[data-hud-frame="kovanye"] .popover{
  box-shadow:0 14px 36px rgb(0 0 0/.58),inset 0 1px 0 rgb(var(--hud-steel-rgb)/.72),inset 0 -2px 0 rgb(var(--hud-recess-rgb)/.88),inset 0 0 0 1px rgb(var(--hud-brass-rgb)/.2)
}
[data-hud-frame="kovanye"] .city-dock::after,
[data-hud-frame="kovanye"] .popover::after{
  inset:3px;
  border:1px solid rgb(var(--hud-brass-rgb)/.34);
  box-shadow:inset 0 0 0 1px rgb(var(--hud-recess-rgb)/.74),0 0 0 1px rgb(var(--hud-steel-rgb)/.16)
}
[data-hud-frame="kovanye"] .city-bottom>[data-hud-module]::before{
  border-top-color:rgb(var(--hud-steel-rgb)/.52);
  border-bottom-color:rgb(var(--hud-recess-rgb)/.9)
}
```

- [ ] **Step 4: Add the failing static-fallback browser test, then verify it passes**

Добавить в `e2e/b8-material-hud.spec.ts`:

```ts
test('Kovanye keeps layered forged material without WebGL animation', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'off', raceAnimation: false },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  const material = await page.locator('#popover').evaluate(element => {
    const root = getComputedStyle(document.documentElement)
    const after = getComputedStyle(element, '::after')
    return {
      steel: root.getPropertyValue('--hud-steel-rgb').trim(),
      brass: root.getPropertyValue('--hud-brass-rgb').trim(),
      border: after.borderTopColor,
      shadow: after.boxShadow,
      events: after.pointerEvents,
    }
  })
  expect(material.steel).toBe('47 51 56')
  expect(material.brass).toBe('164 119 66')
  expect(material.border).not.toBe('rgba(0, 0, 0, 0)')
  expect(material.shadow).not.toBe('none')
  expect(material.events).toBe('none')
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-static-journal.png', fullPage: true })
})
```

Run: `npx playwright test e2e/b8-material-hud.spec.ts --grep "Kovanye keeps layered"`

Expected: PASS, Canvas отсутствует, pseudo-elements не перехватывают ввод.

- [ ] **Step 5: Run focused tests and inspect the static screenshot**

Run: `node --test prototypes/tests/b8-ui-config.test.cjs && npx playwright test e2e/b8-material-hud.spec.ts`

Expected: все tests PASS. Открыть `test-results/visual/b8-kovanye-static-journal.png`: видны тёмная вставка, стальной фацет, латунная кромка и крепления; текст не перекрыт.

- [ ] **Step 6: Commit**

```bash
git add prototypes/b8-ui-config.cjs prototypes/city-command-center-v8.html prototypes/tests/b8-ui-config.test.cjs e2e/b8-material-hud.spec.ts
git commit -m "Build layered static Kovanye HUD material"
```

---

### Task 2: Многоканальный WebGL-материал только для effect 5

**Files:**
- Modify: `prototypes/b8-race-shaders.cjs:15-162`
- Modify: `prototypes/b8-webgl-renderer.cjs:6-10,93-121`
- Test: `prototypes/tests/b8-race-shaders.test.cjs`
- Create: `e2e/b8-kovanye-forged.spec.ts`

**Interfaces:**
- Consumes: существующие region fields `effect`, `color`, `phase`, `intensity`, `hover`, `open`, `eventAge`, `kind`, `connector`.
- Produces: optional region fields `steel: [r,g,b]`, `brass: [r,g,b]`, `pointer: [u,v,active]`; GLSL uniforms `uSteel`, `uBrass`, `uPointer`; `vec4 kovanyeMaterial(...)` и `vec4 kovanyeConnector(...)`.

- [ ] **Step 1: Change the shader catalog test to require a separate forged path**

Заменить первый test в `b8-race-shaders.test.cjs` на:

```js
test('shader catalog keeps scalar races and exposes a multichannel Kovanye path', () => {
  assert.match(VERTEX_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /out vec4 outColor/)
  for (const name of ['humanMaterial', 'reglaneMaterial', 'ksiMaterial', 'mornMaterial', 'tikhieMaterial', 'classicMaterial']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`float ${name}\\(`))
  }
  assert.match(FRAGMENT_SOURCE, /vec4 kovanyeMaterial\(/)
  assert.match(FRAGMENT_SOURCE, /vec4 kovanyeConnector\(/)
  for (const uniform of [
    'uRect', 'uResolution', 'uDpr', 'uTime', 'uAccent', 'uPhase', 'uIntensity',
    'uState', 'uEventAge', 'uKind', 'uEffect', 'uConnector', 'uSteel', 'uBrass', 'uPointer',
  ]) assert.match(FRAGMENT_SOURCE, new RegExp(`uniform .*${uniform}`))
})
```

- [ ] **Step 2: Run the shader test and verify RED**

Run: `node --test prototypes/tests/b8-race-shaders.test.cjs`

Expected: FAIL на отсутствующих `vec4 kovanyeMaterial`, `uSteel`, `uBrass`, `uPointer`.

- [ ] **Step 3: Add forged GLSL functions and isolate the existing scalar path**

Добавить uniforms:

```glsl
uniform vec3 uSteel;
uniform vec3 uBrass;
uniform vec3 uPointer;
```

Заменить старый `float kovanyeMaterial(...)` двумя функциями:

```glsl
vec4 kovanyeMaterial(vec2 p, vec2 uv, float mask, float flow) {
  float age = max(uEventAge, 0.0);
  float active = 1.0 - step(1.8, age);
  float strike = active * exp(-age * 3.4);
  float cooling = active * (1.0 - smoothstep(0.35, 1.8, age));
  float pointerDistance = length((uv - uPointer.xy) * uRect.zw);
  float hoverHeat = uPointer.z * uState.x * exp(-pointerDistance * pointerDistance / 900.0);
  float ambient = 0.07 + 0.035 * sin((flow - uTime * 0.09 + uPhase) * 6.28318);
  float heat = clamp(ambient + hoverHeat * 0.85 + cooling * 0.58 + strike * 0.42, 0.0, 1.0);
  float directional = 0.5 + 0.5 * sin((uv.x * 0.8 + uv.y * 0.2) * 3.14159);
  float reflection = pow(max(0.0, sin((uv.x - uTime * 0.075 + uPhase) * 6.28318)), 18.0);
  float brushed = 0.5 + 0.5 * sin(p.x * 2.3 + p.y * 0.17);
  vec3 steel = uSteel * (0.68 + directional * 0.25 + brushed * 0.035) + vec3(reflection * 0.22);
  float brassMask = 0.18 + 0.32 * pow(abs(uv.y - 0.5) * 2.0, 2.0);
  vec3 metal = mix(steel, uBrass, brassMask);
  vec3 emissive = mix(vec3(0.12, 0.018, 0.006), uAccent * 1.35, clamp(heat * 1.4, 0.0, 1.0));
  vec3 color = mix(metal, emissive, clamp(heat * 0.82, 0.0, 0.88));
  float alpha = mask * (0.55 + reflection * 0.42 + heat * 0.8) * uIntensity * (1.0 + uState.y * 0.25);
  return vec4(color, clamp(alpha, 0.0, 0.42));
}
vec4 kovanyeConnector(vec2 field, vec2 page, float mask) {
  float age = max(uEventAge, 0.0);
  float active = 1.0 - step(1.8, age);
  float progress = clamp(age / 0.72, 0.0, 1.0);
  float head = active * pow(max(0.0, 1.0 - abs(field.y - progress) * 12.0), 3.0);
  float trail = active * step(field.y, progress) * (1.0 - smoothstep(0.0, 0.3, progress - field.y));
  float target = length(page - uConnector[1].zw);
  float arrival = active * smoothstep(0.42, 0.72, age) * (1.0 - smoothstep(0.72, 1.8, age));
  float targetGlow = exp(-target * target / 420.0) * arrival;
  float ambient = 0.08 + 0.04 * sin((field.y - uTime * 0.1 + uPhase) * 6.28318);
  float heat = clamp(ambient + head + trail * 0.35 + targetGlow * 0.8, 0.0, 1.0);
  vec2 cell = floor(page / 7.0);
  float random = fract(sin(dot(cell, vec2(12.9898, 78.233))) * 43758.5453);
  float spark = step(0.985, random) * arrival * (1.0 - smoothstep(6.0, 30.0, target));
  vec3 metal = mix(uSteel * 0.8, uBrass, 0.28);
  vec3 hot = mix(vec3(0.16, 0.025, 0.008), uAccent * 1.45, clamp(heat * 1.35, 0.0, 1.0));
  vec3 color = mix(metal, hot, clamp(heat * 0.9 + spark * 0.4, 0.0, 1.0));
  float alpha = mask * (0.5 + heat * 1.1) * uIntensity + targetGlow * 0.16 + spark * 0.22;
  return vec4(color, clamp(alpha, 0.0, 0.48));
}
```

Заменить `main()` следующим кодом, сохранив scalar-путь остальных рас:

```glsl
void main() {
  vec2 page = vec2(gl_FragCoord.x, uResolution.y * uDpr - gl_FragCoord.y) / uDpr;
  vec2 p = page - uRect.xy;
  vec2 uv = p / max(uRect.zw, vec2(1.0));
  float mask = frameMask(p), flow = uv.x;
  vec2 field = vec2(0.0);
  if (uKind == 1) mask *= 0.55;
  else if (uKind == 2) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w + 1.0))) * 0.35;
  else if (uKind == 3) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w))) * step(p.x, min(64.0, uRect.z)) * 0.45;
  else if (uKind == 4) {
    field = connectorField(page);
    mask = 1.0 - smoothstep(1.0, 3.0, field.x);
    flow = field.y;
  }
  if (uEffect == 5) {
    outColor = uKind == 4 ? kovanyeConnector(field, page, mask) : kovanyeMaterial(p, uv, mask, flow);
    return;
  }
  float material = humanMaterial(uv, uTime, uPhase);
  if (uEffect == 1) material = reglaneMaterial(uv, uTime, uPhase);
  else if (uEffect == 2) material = ksiMaterial(uv, uTime, uPhase);
  else if (uEffect == 3) material = mornMaterial(uv, uTime, uPhase);
  else if (uEffect == 4) material = tikhieMaterial(uv, uTime, uPhase);
  else if (uEffect == 6) material = classicMaterial(uv, uTime, uPhase);
  if (uKind == 4) material = racialConnector(uEffect, field, page, uTime, uPhase);
  float event = uEventAge < 1.6 ? exp(-max(uEventAge, 0.0) * 5.0) : 0.0;
  float head = pow(max(0.0, 1.0 - abs(fract(flow - uTime * 0.7 + uPhase) - 0.5) * 2.0), 14.0);
  float state = 1.0 + (uState.x + uState.y) * 0.12;
  float alpha = mask * (material + head * 0.18 + event * 0.45) * uIntensity * state;
  outColor = vec4(uAccent, clamp(alpha, 0.0, uIntensity * 1.5));
}
```

Удалить ветку `effect == 5` из scalar `racialConnector` нельзя в этой задаче: она остаётся недостижимой для нового пути, но удаление не требуется и увеличивает diff. Остальные scalar-функции не менять.

- [ ] **Step 4: Pass optional material and pointer uniforms without changing other race colors**

В `b8-webgl-renderer.cjs` добавить constants:

```js
const DEFAULT_POINTER = new Float32Array([0.5, 0.5, 0])
const DEFAULT_STEEL = new Float32Array([47 / 255, 51 / 255, 56 / 255])
const DEFAULT_BRASS = new Float32Array([164 / 255, 119 / 255, 66 / 255])
```

Добавить `'uSteel', 'uBrass', 'uPointer'` в `UNIFORM_NAMES`. В region loop перед `drawArrays` добавить:

```js
gl.uniform3fv(uniforms.uSteel, region.steel || DEFAULT_STEEL)
gl.uniform3fv(uniforms.uBrass, region.brass || DEFAULT_BRASS)
gl.uniform3fv(uniforms.uPointer, region.pointer || DEFAULT_POINTER)
```

- [ ] **Step 5: Add real WebGL compile, material-channel and cooling tests**

Создать `e2e/b8-kovanye-forged.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function renderForged(page: any, overrides: Record<string, unknown> = {}) {
  return page.evaluate((changes: Record<string, unknown>) => {
    const canvas = document.createElement('canvas')
    const renderer = (window as any).B8WebGLRenderer.create({ canvas, onError: String })
    renderer.resize(160, 100, 1)
    const region = {
      id: 'forged-test', x: 20, y: 20, width: 120, height: 60, kind: 0,
      effect: 5, color: [0.9, 0.16, 0.08], steel: [47 / 255, 51 / 255, 56 / 255],
      brass: [164 / 255, 119 / 255, 66 / 255], pointer: [0.5, 0.5, 0],
      phase: 0.25, intensity: 0.18, hover: 0, open: 0, eventAge: 99,
      ...changes,
    }
    renderer.render({ time: 1.25, regions: [region] })
    const diagnostics = renderer.diagnostics()
    const signature = canvas.toDataURL()
    renderer.dispose()
    return { diagnostics, signature }
  }, overrides)
}

test('forged shader compiles and has no GL errors', async ({ page }) => {
  await page.goto(prototype)
  const result = await renderForged(page)
  expect(result.diagnostics.programLinked).toBe(true)
  expect(result.diagnostics.glError).toBe(0)
  expect(result.diagnostics.drawCalls).toBe(1)
})

test('pointer position changes forged heat and cooling returns to the identical idle frame', async ({ page }) => {
  await page.goto(prototype)
  const left = await renderForged(page, { pointer: [0.1, 0.5, 1], hover: 1 })
  const right = await renderForged(page, { pointer: [0.9, 0.5, 1], hover: 1 })
  const ignition = await renderForged(page, { eventAge: 0.1 })
  const cooling = await renderForged(page, { eventAge: 1.1 })
  const cooled = await renderForged(page, { eventAge: 2.0 })
  const idle = await renderForged(page, { eventAge: 99 })
  expect(left.signature).not.toBe(right.signature)
  expect(ignition.signature).not.toBe(cooling.signature)
  expect(cooled.signature).toBe(idle.signature)
})

test('custom accent changes heat without replacing steel and brass uniforms', async ({ page }) => {
  await page.goto(prototype)
  const red = await renderForged(page, { color: [0.9, 0.16, 0.08], eventAge: 0.4 })
  const green = await renderForged(page, { color: [0.16, 0.9, 0.3], eventAge: 0.4 })
  expect(red.signature).not.toBe(green.signature)
  const tokens = await page.evaluate(() => ({
    steel: (window as any).B8UIConfig.hudMaterials.kovanye['--hud-steel-rgb'],
    brass: (window as any).B8UIConfig.hudMaterials.kovanye['--hud-brass-rgb'],
  }))
  expect(tokens).toEqual({ steel: '47 51 56', brass: '164 119 66' })
})
```

- [ ] **Step 6: Run focused shader tests and verify GREEN**

Run: `node --test prototypes/tests/b8-race-shaders.test.cjs && npx playwright test e2e/b8-kovanye-forged.spec.ts e2e/b8-race-webgl.spec.ts --grep "forged shader|pointer position|custom accent|compiles links"`

Expected: PASS; compile/link и семь существующих race draw calls продолжают работать.

- [ ] **Step 7: Commit**

```bash
git add prototypes/b8-race-shaders.cjs prototypes/b8-webgl-renderer.cjs prototypes/tests/b8-race-shaders.test.cjs e2e/b8-kovanye-forged.spec.ts
git commit -m "Add multichannel Kovanye forged WebGL material"
```

---

### Task 3: Pointer-local hover, плавное остывание и шейдерный удар

**Files:**
- Modify: `prototypes/b8-race-animation-model.cjs`
- Modify: `prototypes/b8-race-animation.cjs:19-35,37-127,135-303`
- Test: `prototypes/tests/b8-race-animation-model.test.cjs`
- Test: `e2e/b8-kovanye-forged.spec.ts`

**Interfaces:**
- Consumes: `renderer.render({ regions })` и optional `steel`, `brass`, `pointer` из Task 2.
- Produces: `interactionLevel(current, target, elapsed): number`; region `hover` как float для Кованых; `pulse(id, started?)`; pointer/focus/press listeners без изменения команд.

- [ ] **Step 1: Write failing interaction-envelope tests**

Добавить в `b8-race-animation-model.test.cjs`:

```js
test('Kovanye interaction rises and cools continuously with clamped elapsed time', () => {
  assert.equal(model.interactionLevel(0, 1, 0), 0)
  assert.equal(model.interactionLevel(1, 0, 0), 1)
  assert.ok(model.interactionLevel(0, 1, 0.25) > 0.85)
  assert.ok(model.interactionLevel(1, 0, 0.25) < 0.3)
  assert.equal(model.interactionLevel(0.4, 1, -5), 0.4)
  const reversed = model.interactionLevel(0.8, 0, 0.1)
  assert.ok(reversed > 0 && reversed < 0.8)
})
```

- [ ] **Step 2: Run the model test and verify RED**

Run: `node --test prototypes/tests/b8-race-animation-model.test.cjs`

Expected: FAIL `model.interactionLevel is not a function`.

- [ ] **Step 3: Implement the pure interaction envelope**

В `b8-race-animation-model.cjs` добавить и экспортировать:

```js
function interactionLevel(current, target, elapsed) {
  const age = Math.max(0, Number.isFinite(elapsed) ? elapsed : 0)
  const rate = target ? 8 : 5
  return target + (current - target) * Math.exp(-rate * age)
}
```

Изменить return:

```js
return { EFFECT_IDS, KIND_IDS, effectForMotion, shouldAnimate, stablePhase, interactionLevel }
```

- [ ] **Step 4: Add browser interaction assertions before adapter changes**

Добавить в `e2e/b8-kovanye-forged.spec.ts`:

```ts
test('real pointer movement heats a Kovanye utility and pointerdown fires a forge pulse', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  const utility = page.locator('[data-utility="journal"]')
  const box = await utility.boundingBox()
  if (!box) throw new Error('journal utility has no bounds')
  await page.mouse.move(box.x + 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const left = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.mouse.move(box.x + box.width - 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const right = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(left).not.toBe(right)
  await page.mouse.down()
  const pressed = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.mouse.up()
  expect(pressed).not.toBe(right)
  await page.mouse.move(0, 0)
  await page.waitForTimeout(450)
  const cooled = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(cooled).not.toBe(pressed)
  await utility.evaluate(element => element.blur())
  await utility.focus()
  await page.waitForTimeout(220)
  const focused = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(focused).not.toBe(cooled)
})
```

Run: `npx playwright test e2e/b8-kovanye-forged.spec.ts --grep "real pointer"`

Expected: FAIL, потому что pointer positions и pointerdown pulse ещё не передаются.

- [ ] **Step 5: Implement Kovanye-only pointer and interaction tracking**

В `create(...)` добавить maps после `pulses`:

```js
const interactions = new Map()
const pointers = new Map()
```

Добавить helpers после `accentColor()`:

```js
function rgbToken(name, fallback) {
  const channels = getComputedStyle(root).getPropertyValue(name).trim().split(/[ ,]+/).map(Number)
  return channels.length === 3 && channels.every(Number.isFinite) ? channels.map(value => value / 255) : fallback
}
function interactionAt(id, time) {
  const state = interactions.get(id)
  return state ? model.interactionLevel(state.value, state.target, time - state.since) : 0
}
function setInteraction(region, target, event) {
  const time = performance.now() / 1000
  const previous = interactions.get(region.id)
  const current = previous ? interactionAt(region.id, time) : region.hover
  interactions.set(region.id, { value: current, target, since: time })
  if (event) {
    const rect = region.element.getBoundingClientRect()
    const keyboard = event.type.startsWith('focus')
    const x = keyboard ? 0.5 : Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width))
    const y = keyboard ? 0.5 : Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height))
    pointers.set(region.id, [x, y, 1])
  }
}
```

В `collect()` один раз получить `steel` и `brass`:

```js
const steel = rgbToken('--hud-steel-rgb', [47 / 255, 51 / 255, 56 / 255])
const brass = rgbToken('--hud-brass-rgb', [164 / 255, 119 / 255, 66 / 255])
```

В object каждого обычного региона заменить `hover` и добавить material/pointer:

```js
steel,
brass,
pointer: pointers.get(id) || [0.5, 0.5, 0],
hover: effect === model.EFFECT_IDS.kovanye ? interactionAt(id, time) : (element.matches(':hover') ? 1 : 0),
```

В `render(time)` перед `renderer.render(...)` обновлять age и текущий hover без DOM-query:

```js
for (const region of regions) {
  if (pulses.has(region.id)) region.eventAge = eventAge(region.id, time)
  if (region.effect === model.EFFECT_IDS.kovanye && region.kind !== model.KIND_IDS.connector) {
    region.hover = interactionAt(region.id, time)
  }
}
renderer.render({ time, regions })
```

Заменить event handlers. `hover` вызывает `setInteraction` только на enter/leave/focus, а `move` меняет только координаты и не перезапускает envelope:

```js
function hover(event, value) {
  const region = findRegion(event.target)
  if (!region) return
  if (region.effect === model.EFFECT_IDS.kovanye) setInteraction(region, value, event)
  else region.hover = value
}
function move(event) {
  const region = findRegion(event.target)
  if (!region || region.effect !== model.EFFECT_IDS.kovanye || region.hover <= 0) return
  const rect = region.element.getBoundingClientRect()
  pointers.set(region.id, [
    Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width)),
    Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height)),
    1,
  ])
}
function press(event) {
  if (event.button !== 0) return
  const region = findRegion(event.target)
  if (region && region.effect === model.EFFECT_IDS.kovanye) {
    setInteraction(region, 1, event)
    pulse(region.id)
  }
}
function click(event) {
  const region = findRegion(event.target)
  if (region && (region.effect !== model.EFFECT_IDS.kovanye || event.detail === 0)) pulse(region.id)
}
```

Изменить `pulse`, чтобы поддержать воспроизводимые кадры:

```js
function pulse(id, started = performance.now() / 1000) {
  pulses.set(id, started)
  boostUntil = performance.now() + 800
  for (const region of regions) if (region.id === id) region.eventAge = 0
  ensureLoop()
}
```

В `stop()` очистить transient interaction state:

```js
interactions.clear()
pointers.clear()
```

Добавить listeners в setup и симметрично удалить в `destroy()`:

```js
frame.addEventListener('pointermove', move)
frame.addEventListener('pointerdown', press)
frame.addEventListener('click', click)
```

```js
frame.removeEventListener('pointermove', move)
frame.removeEventListener('pointerdown', press)
frame.removeEventListener('click', click)
```

Старый единственный `frame.addEventListener('click', click)` не дублировать. Для остальных рас поведение остаётся binary hover + click pulse.

- [ ] **Step 6: Run interaction tests and inspect hover/press frames**

Run: `node --test prototypes/tests/b8-race-animation-model.test.cjs && npx playwright test e2e/b8-kovanye-forged.spec.ts`

Expected: PASS. Сохранить дополнительные screenshots при необходимости через Playwright, но не менять layout и не добавлять CSS glow для этих состояний.

- [ ] **Step 7: Commit**

```bash
git add prototypes/b8-race-animation-model.cjs prototypes/b8-race-animation.cjs prototypes/tests/b8-race-animation-model.test.cjs e2e/b8-kovanye-forged.spec.ts
git commit -m "Add Kovanye pointer heat and forge press effects"
```

---

### Task 4: Единый нагрев connector, здания и открываемого окна

**Files:**
- Modify: `prototypes/b8-race-animation.cjs:224-267`
- Modify: `prototypes/city-command-center-v8.html:1424-1438,1543-1555`
- Test: `e2e/b8-kovanye-forged.spec.ts`
- Test: `e2e/b8-race-webgl.spec.ts`

**Interfaces:**
- Consumes: `pulse(id, started?)` из Task 3 и GLSL `uEventAge` phases из Task 2.
- Produces: `openPanel(id, started?)`, `heatConnector(id, started?)`, `debug().pulseCount`; существующие `openBuilding`/`setCityActive` публикуют декоративные импульсы, не ожидая анимацию.

- [ ] **Step 1: Write the failing opening-choreography test**

Добавить в `e2e/b8-kovanye-forged.spec.ts`:

```ts
test('opening a building links connector ignition target heat panel cooling and a quiet selected state', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).toggleBuilding('bar'))
  await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().connectorCount)).toBe(1)
  const capture = async (age: number, name: string) => {
    const signature = await page.evaluate((time: number) => {
      ;(window as any).b8RaceAnimation.renderAt(time)
      return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
    }, age)
    await page.screenshot({ path: `test-results/visual/b8-kovanye-open-${name}.png`, fullPage: true })
    return signature
  }
  await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.openPanel('bar', 10)
    ;(window as any).b8RaceAnimation.heatConnector('bar', 10)
  })
  const ignition = await capture(10.1, 'ignition')
  const arrival = await capture(10.8, 'arrival')
  const cooling = await capture(11.4, 'cooling')
  const quiet = await capture(12.0, 'quiet')
  expect(new Set([ignition, arrival, cooling, quiet]).size).toBe(4)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug().pulseCount)).toBeLessThanOrEqual(2)
  await page.evaluate(() => {
    for (let index = 0; index < 8; index += 1) {
      ;(window as any).b8RaceAnimation.openPanel('bar', 20)
      ;(window as any).b8RaceAnimation.heatConnector('bar', 20)
    }
  })
  expect(await page.evaluate(() => (window as any).b8RaceAnimation.debug().pulseCount)).toBe(2)
})
```

- [ ] **Step 2: Run the choreography test and verify RED**

Run: `npx playwright test e2e/b8-kovanye-forged.spec.ts --grep "opening a building"`

Expected: FAIL `b8RaceAnimation.openPanel is not a function`.

- [ ] **Step 3: Add bounded public heat events**

В `b8-race-animation.cjs` добавить:

```js
function openPanel(id, started = performance.now() / 1000) {
  if (root.dataset.hudMotion !== 'kovanye') return
  pulse(`frame:${id}`, started)
}
function heatConnector(id, started = performance.now() / 1000) {
  if (root.dataset.hudMotion !== 'kovanye') return
  pulse(`connector:${id}`, started)
}
```

Добавить `pulseCount: pulses.size` в `debug()` и экспортировать API:

```js
return { sync, invalidate, pulse, openPanel, heatConnector, renderAt, debug, destroy }
```

Повторные события используют тот же Map key, поэтому timestamps заменяются, а яркость и число pulses не накапливаются.

- [ ] **Step 4: Publish events from existing opening functions**

В конце `openBuilding(id)` заменить строку invalidate на:

```js
refreshB8EditorControls();window.b8RaceAnimation?.openPanel(id);window.b8RaceAnimation?.invalidate();
```

В `setCityActive(id)` сразу после проверок label/hotspot сохранить смену цели:

```js
const changed=cityActiveBuilding!==id;
```

После установки path/target и перед `requestAnimationFrame` добавить:

```js
if(changed)window.b8RaceAnimation?.heatConnector(id);
```

Существующие `openBuilding` и `setCityActive` остаются синхронными; `toggleBuilding` по-прежнему вызывает их в прежнем порядке. Другие races из-за guard в public methods не получают новых pulses.

- [ ] **Step 5: Run choreography and lifecycle regressions**

Run: `npx playwright test e2e/b8-kovanye-forged.spec.ts e2e/b8-race-webgl.spec.ts`

Expected: PASS. Четыре captured phase отличаются, повторные открытия ограничены двумя pulse keys, reduced-motion/context loss и остальные races продолжают проходить.

Визуально открыть `b8-kovanye-open-ignition.png`, `arrival.png`, `cooling.png`, `quiet.png`: горячая головная зона идёт по существующей линии, цель и рамка получают отражённый свет, затем остаётся спокойный selected accent.

- [ ] **Step 6: Commit**

```bash
git add prototypes/b8-race-animation.cjs prototypes/city-command-center-v8.html e2e/b8-kovanye-forged.spec.ts e2e/b8-race-webgl.spec.ts
git commit -m "Choreograph Kovanye connector ignition and cooling"
```

---

### Task 5: Визуальная матрица, отсутствие побочных эффектов и полный регресс

**Files:**
- Modify: `e2e/b8-kovanye-forged.spec.ts`
- Modify: `e2e/b8-material-hud.spec.ts`
- Reference: `../docs/superpowers/specs/2026-11-09-b8-kovanye-forged-material-design.md`

**Interfaces:**
- Consumes: весь предыдущий функционал и существующие test suites.
- Produces: свежие screenshots статики, hover, press, connector/open phases, mobile, mixed presets и представителей остальных рас; фактические результаты полного регресса.

- [ ] **Step 1: Add responsive, mixed-preset and non-interference visual coverage**

Добавить в `e2e/b8-kovanye-forged.spec.ts`:

```ts
test('Kovanye visual matrix covers static animated mixed mobile and other races', async ({ page }) => {
  test.setTimeout(120000)
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    const size = `${viewport.width}x${viewport.height}`
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'kovanye', motion: 'off', raceAnimation: false },
      paletteSettings: { space: 'kovanye', planet: 'kovanye' },
    }))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-static-${size}.png`, fullPage: true })
    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    }))
    await page.evaluate(() => (window as any).openBuilding('archive'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-government-${size}.png`, fullPage: true })
    await page.evaluate(() => (window as any).openBuilding('bar'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-bar-${size}.png`, fullPage: true })
    await page.evaluate(() => (window as any).openBuilding('settings'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-settings-${size}.png`, fullPage: true })
    await page.evaluate(() => (window as any).openBuilding('inventory'))
    await expect(page.locator('.inventory-transfer button:disabled')).toBeVisible()
    await expect(page.locator('.inventory-transfer button:disabled')).toHaveCSS('opacity', '0.45')
    await page.screenshot({ path: `test-results/visual/b8-kovanye-disabled-${size}.png`, fullPage: true })
    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'ksi', motion: 'kovanye', raceAnimation: true },
      paletteSettings: { space: 'morn', planet: 'morn' },
    }))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-mixed-${size}.png`, fullPage: true })
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  }
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-mobile-390x844.png', fullPage: true })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { frame: raceId, motion: raceId, raceAnimation: true },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.evaluate(() => (window as any).openBuilding('journal'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-regression-${race}.png`, fullPage: true })
  }
})
```

Добавить в существующий visual matrix Кованых в космосе и редакторе, не меняя DOM:

```ts
test('Kovanye material remains usable in space and editor mode', async ({ page }) => {
  await page.goto(`${prototype}?race=kovanye`)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-space.png', fullPage: true })
  await page.evaluate(() => (window as any).setB8EditorMode(true))
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-editor.png', fullPage: true })
  await page.evaluate(() => (window as any).setB8EditorMode(false))
})
```

- [ ] **Step 2: Run all prototype unit tests**

Run: `node --test prototypes/tests/*.test.cjs`

Expected: PASS для всех prototype tests; shader catalog и interaction envelope включены.

- [ ] **Step 3: Run full Vitest and server tests**

Run: `npm test && npm run test:server`

Expected: все 45 тестовых файлов Vitest и server Node tests PASS; фактические количества записать из свежего вывода, не копировать старые.

- [ ] **Step 4: Run the complete Playwright regression in bounded chunks**

Run: `npm run test:e2e`

Expected: все browser scenarios PASS. Если команда упирается только во внешний лимит выполнения агента, повторить оставшиеся файлы отдельными точечными командами; повторять именно failed tests, а не объявлять весь прогон успешным без evidence.

При необходимости отдельные команды:

```bash
npx playwright test e2e/b8-kovanye-forged.spec.ts e2e/b8-race-webgl.spec.ts e2e/b8-material-hud.spec.ts
npx playwright test e2e/b8-race-packs.spec.ts e2e/b8-race-government.spec.ts e2e/b8-race-bartenders.spec.ts
```

- [ ] **Step 5: Perform mandatory visual review**

Открыть и сравнить свежие screenshots:

- static `1440 × 900`: сталь/латунь/канавки видны без Canvas;
- ignition/arrival/cooling/quiet: нет скачка layout, накопленной яркости или перекрытия текста;
- government/bar/settings: primary и secondary actions различимы, utility не ярче основных действий;
- space/editor: hitbox и редактор доступны, NPC/иконки не сдвинуты;
- mixed: рамка Кси и палитра Морн сохранены, только motion Кованых добавляет тепло;
- mobile `390 × 844`: нет горизонтального overflow, настройки прокручиваются;
- human/ksi regression: прежний scalar-материал не получил латунь или кузнечный жар.

Если визуальный дефект найден, вернуться к соответствующей задаче, добавить failing regression test и исправить до полного повторного прогона.

- [ ] **Step 6: Check the final diff and workspace**

Из корня проекта:

```bash
git diff --check
git status --short --branch
git log -5 --oneline
```

Expected: нет whitespace errors и посторонних файлов; в log видны пять атомарных commits задач. Temporary test servers остановлены.

- [ ] **Step 7: Commit test coverage and report only verified results**

```bash
git add e2e/b8-kovanye-forged.spec.ts e2e/b8-material-hud.spec.ts
git commit -m "Verify Kovanye forged material across B8"
```

В отчёте указать фактические test counts, commits, визуально просмотренные состояния и ограничение «только B8». Preview только:

`prototypes/city-command-center-v8.html?layout=8V&race=kovanye`.
