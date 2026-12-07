# B8 Racial WebGL Animation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Добавить в канонический B8 отдельно включаемый WebGL2-режим с постоянными расовыми эффектами, модульными живыми рамками и полным статичным fallback.

**Architecture:** Чистая модель определяет effect id, фазы и право на запуск; общий GLSL 300 es shader рисует параметрические регионы на одном прозрачном Canvas. DOM-адаптер только собирает bounds и состояния существующего B8, а `b8-appearance.cjs` остаётся источником разрешённого motion preset. Браузерный renderer изолирован, чтобы позже заменить его Kotlin/GLSL 330 core адаптером без переписывания визуальных алгоритмов.

**Tech Stack:** автономный HTML/CSS/vanilla JS, UMD/CommonJS, WebGL2/GLSL 300 es, Node `node:test`, Playwright, существующий Vite. Сторонние ассеты и зависимости не используются.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новые макеты не создавать.
- Сначала B8 и визуальное одобрение владельца; живой Compose/React UI и render contract не менять.
- Не менять игровые правила, Save Format v1, corelib, `FlightSession`, DOM-порядок интерактивных элементов, hitbox и редактор.
- Utility остаются 34 × 34 px с шагом 40 px; координаты NPC и editor overrides не меняются.
- `appearance.raceAnimation` по умолчанию `false`; reduced-motion и `motion: off` полностью останавливают дополнительный renderer.
- Эффект выбирается по фактически разрешённому `data-hud-motion`; palette/frame/motion остаются независимыми.
- Один Canvas с `pointer-events:none`, один RAF, DPR не выше `1.5`, спокойный режим около 30 fps и события до 60 fps.
- Основной текст и фактические числа не искажаются и не исчезают; вспышки не чаще 3 Гц; layout не анимируется.
- Никаких новых пакетов, сетевых запросов и сторонних ассетов; все визуальные формы процедурные и собственные.
- Новый код разрабатывается через failing test → минимальная реализация → passing test; после проверок не оставлять самостоятельно запущенный dev-server.

---

### Task 1: Настройка расовой анимации и resolver

**Files:**
- Modify: `ui-web/prototypes/b8-ui-config.cjs:142-144`
- Modify: `ui-web/prototypes/b8-appearance.cjs:6-20`
- Test: `ui-web/prototypes/tests/b8-ui-config.test.cjs`
- Test: `ui-web/prototypes/tests/b8-appearance.test.cjs`
- Test: `ui-web/prototypes/tests/b8-ui-settings.test.cjs`

**Interfaces:**
- Produces: `config.appearance = {frame:'auto',motion:'auto',reducedMotion:false,raceAnimation:false}`.
- Produces: `applyAppearance(...)` returns `{frame,motion,reducedMotion,raceAnimation}` and writes `data-race-animation`.
- Consumes: existing versioned settings store; boolean type checking and JSON round trip already provided by `b8-ui-settings.cjs`.

- [ ] **Step 1: Write failing tests**

Update the exact appearance assertion in `b8-ui-config.test.cjs`:

```js
assert.deepEqual(config.appearance, {
  frame: 'auto', motion: 'auto', reducedMotion: false, raceAnimation: false,
})
```

Append to `b8-appearance.test.cjs`:

```js
test('race animation is opt-in and reduced motion always wins', () => {
  const enabled = { ...config, appearance: { ...config.appearance, raceAnimation: true } }
  const target = root()
  assert.deepEqual(applyAppearance(target, { config, paletteId: 'ksi' }), {
    frame: 'ksi', motion: 'ksi', reducedMotion: false, raceAnimation: false,
  })
  assert.equal(target.dataset.raceAnimation, 'false')
  assert.equal(applyAppearance(target, { config: enabled, paletteId: 'ksi' }).raceAnimation, true)
  assert.equal(target.dataset.raceAnimation, 'true')
  assert.equal(applyAppearance(target, {
    config: enabled, paletteId: 'ksi', systemReducedMotion: true,
  }).raceAnimation, false)
  assert.equal(target.dataset.raceAnimation, 'false')
})
```

Update existing resolver expected objects to include `raceAnimation:false`; explicit test configs must spread `config.appearance` before overriding fields. Append to `b8-ui-settings.test.cjs`:

```js
test('race animation persists and invalid type is atomic', () => {
  const { settings } = fixture()
  settings.apply({ appearance: { raceAnimation: true } })
  assert.equal(settings.get().config.appearance.raceAnimation, true)
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ appearance: { raceAnimation: 'yes' } }), /appearance.raceAnimation must be boolean/)
  assert.equal(settings.exportSettings(), before)
  const target = fixture()
  target.settings.importSettings(before)
  assert.equal(target.settings.get().config.appearance.raceAnimation, true)
})
```

- [ ] **Step 2: Run tests to verify RED**

Run from `ui-web`:

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-appearance.test.cjs prototypes/tests/b8-ui-settings.test.cjs
```

Expected: FAIL because `raceAnimation` is absent and resolver returns only three fields.

- [ ] **Step 3: Implement defaults and resolution**

Use this default in `b8-ui-config.cjs`:

```js
appearance: Object.freeze({ frame: 'auto', motion: 'auto', reducedMotion: false, raceAnimation: false }),
```

Use this resolver tail in `b8-appearance.cjs`, preserving existing token application:

```js
const reducedMotion = Boolean(systemReducedMotion || choice.reducedMotion || safeMotion === 'off')
const raceAnimation = Boolean(choice.raceAnimation && !reducedMotion)
rootElement.dataset.hudFrame = safeFrame
rootElement.dataset.hudMotion = safeMotion
rootElement.dataset.reducedMotion = String(reducedMotion)
rootElement.dataset.raceAnimation = String(raceAnimation)
for (const [name, value] of Object.entries(config.hudMaterials[safeFrame])) rootElement.style.setProperty(name, value)
for (const [name, value] of Object.entries(config.motionPresets[safeMotion].tokens)) rootElement.style.setProperty(name, value)
return { frame: safeFrame, motion: safeMotion, reducedMotion, raceAnimation }
```

No `b8-ui-settings.cjs` production change is needed: the existing schema inherits the new boolean from `config.appearance`.

- [ ] **Step 4: Run focused and all prototype unit tests**

```bash
node --test prototypes/tests/b8-ui-config.test.cjs prototypes/tests/b8-appearance.test.cjs prototypes/tests/b8-ui-settings.test.cjs
node --test prototypes/tests/*.test.cjs
```

Expected: all PASS.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-ui-config.cjs ui-web/prototypes/b8-appearance.cjs ui-web/prototypes/tests/b8-ui-config.test.cjs ui-web/prototypes/tests/b8-appearance.test.cjs ui-web/prototypes/tests/b8-ui-settings.test.cjs
git commit -m "Add opt-in B8 racial animation setting"
```

---

### Task 2: Чистая модель эффектов и общий GLSL-каталог

**Files:**
- Create: `ui-web/prototypes/b8-race-animation-model.cjs`
- Create: `ui-web/prototypes/b8-race-shaders.cjs`
- Test: `ui-web/prototypes/tests/b8-race-animation-model.test.cjs`
- Test: `ui-web/prototypes/tests/b8-race-shaders.test.cjs`

**Interfaces:**
- Produces: `EFFECT_IDS = {human:0,reglane:1,ksi:2,morn:3,tikhie:4,kovanye:5,'classic-green':6}`.
- Produces: `KIND_IDS = {frame:0,icon:1,number:2,label:3,connector:4}`.
- Produces: `stablePhase(id):number`, `effectForMotion(motion):number`, `shouldAnimate({enabled,reducedMotion,motion}):boolean`.
- Produces: `B8RaceShaders.VERTEX_SOURCE` and `FRAGMENT_SOURCE` for WebGL2.

- [ ] **Step 1: Write failing model and shader-catalog tests**

Create `b8-race-animation-model.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const model = require('../b8-race-animation-model.cjs')

test('all motion presets map to effects and off is disabled', () => {
  assert.deepEqual(Object.values(model.EFFECT_IDS), [0, 1, 2, 3, 4, 5, 6])
  assert.equal(model.effectForMotion('ksi'), 2)
  assert.equal(model.effectForMotion('off'), -1)
  assert.equal(model.effectForMotion('unknown'), -1)
  assert.equal(model.shouldAnimate({ enabled: true, reducedMotion: false, motion: 'ksi' }), true)
  for (const input of [
    { enabled: false, reducedMotion: false, motion: 'ksi' },
    { enabled: true, reducedMotion: true, motion: 'ksi' },
    { enabled: true, reducedMotion: false, motion: 'off' },
  ]) assert.equal(model.shouldAnimate(input), false)
})

test('stable phase is bounded reproducible and id dependent', () => {
  for (const id of ['dock', 'popover:journal', 'icon:inventory', 'connector:bar']) {
    const value = model.stablePhase(id)
    assert.ok(value >= 0 && value < 1)
    assert.equal(model.stablePhase(id), value)
  }
  assert.notEqual(model.stablePhase('bar'), model.stablePhase('archive'))
})
```

Create `b8-race-shaders.test.cjs`:

```js
const test = require('node:test')
const assert = require('node:assert/strict')
const { VERTEX_SOURCE, FRAGMENT_SOURCE } = require('../b8-race-shaders.cjs')

test('shader catalog has WebGL2 entry points and every race material', () => {
  assert.match(VERTEX_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /out vec4 outColor/)
  for (const name of ['humanMaterial', 'reglaneMaterial', 'ksiMaterial', 'mornMaterial', 'tikhieMaterial', 'kovanyeMaterial', 'classicMaterial']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`float ${name}\\(`))
  }
  for (const uniform of ['uRect', 'uResolution', 'uTime', 'uAccent', 'uPhase', 'uIntensity', 'uState', 'uEventAge', 'uKind', 'uEffect', 'uConnector']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`uniform .*${uniform}`))
  }
})
```

- [ ] **Step 2: Run tests to verify RED**

```bash
node --test prototypes/tests/b8-race-animation-model.test.cjs prototypes/tests/b8-race-shaders.test.cjs
```

Expected: FAIL because both modules do not exist.

- [ ] **Step 3: Implement the pure model**

Create `b8-race-animation-model.cjs` with the existing UMD pattern and this API:

```js
const EFFECT_IDS = Object.freeze({ human: 0, reglane: 1, ksi: 2, morn: 3, tikhie: 4, kovanye: 5, 'classic-green': 6 })
const KIND_IDS = Object.freeze({ frame: 0, icon: 1, number: 2, label: 3, connector: 4 })
function effectForMotion(motion) { return Object.hasOwn(EFFECT_IDS, motion) ? EFFECT_IDS[motion] : -1 }
function shouldAnimate({ enabled, reducedMotion, motion }) {
  return Boolean(enabled && !reducedMotion && effectForMotion(motion) >= 0)
}
function stablePhase(id) {
  let hash = 2166136261
  for (let index = 0; index < id.length; index += 1) {
    hash ^= id.charCodeAt(index)
    hash = Math.imul(hash, 16777619)
  }
  return (hash >>> 0) / 4294967296
}
```

Export all five names through the UMD factory.

- [ ] **Step 4: Implement shared shader entry points and race functions**

Create `b8-race-shaders.cjs` exporting template strings. Vertex shader uses one fullscreen triangle:

```glsl
#version 300 es
precision highp float;
out vec2 vUv;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vUv = p;
  gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
```

Fragment shader declares the tested uniforms and these exact material functions:

```glsl
float humanMaterial(vec2 p, float t, float phase) {
  float scan = pow(max(0.0, sin((p.y * 36.0 - t * 3.0 + phase) * 6.28318)), 18.0);
  float data = step(0.82, fract(p.x * 7.0 - t * 0.7 + phase));
  return 0.16 + scan * 0.52 + data * 0.18;
}
float reglaneMaterial(vec2 p, float t, float phase) {
  float ink = pow(max(0.0, sin((p.x - t * 0.12 + phase) * 6.28318)), 10.0);
  float seal = 0.5 + 0.5 * sin(t * 1.2 + phase * 6.28318);
  return 0.20 + ink * 0.48 + seal * 0.08;
}
float ksiMaterial(vec2 p, float t, float phase) {
  float flow = sin(p.x * 15.0 + sin(p.y * 9.0 + t) - t * 2.0 + phase * 6.28318);
  float drop = pow(max(0.0, sin((p.x - t * 0.55 + phase) * 6.28318)), 14.0);
  return 0.24 + flow * 0.10 + drop * 0.48;
}
float mornMaterial(vec2 p, float t, float phase) {
  float breath = 0.5 + 0.5 * sin(t * 0.65 + phase * 6.28318);
  float vein = pow(abs(sin(p.x * 19.0 + sin(p.y * 12.0 + t * 0.4))), 20.0);
  return 0.16 + breath * 0.16 + vein * 0.28;
}
float tikhieMaterial(vec2 p, float t, float phase) {
  float air = sin(p.x * 11.0 + p.y * 7.0 - t * 1.4 + phase * 6.28318);
  float vortex = sin(atan(p.y - 0.5, p.x - 0.5) * 3.0 + t * 1.8);
  return 0.13 + air * 0.07 + vortex * 0.06;
}
float kovanyeMaterial(vec2 p, float t, float phase) {
  float heat = pow(max(0.0, sin((p.x - t * 0.45 + phase) * 6.28318)), 16.0);
  float spark = step(0.996, fract(sin(dot(floor(p * 90.0 + t), vec2(12.9898, 78.233))) * 43758.5453));
  return 0.16 + heat * 0.55 + spark * 0.32;
}
float classicMaterial(vec2 p, float t, float phase) {
  return 0.15 + pow(max(0.0, sin((p.y - t * 0.08 + phase) * 6.28318)), 22.0) * 0.24;
}
```

Declare and use these shared helpers verbatim; `uConnector[0]` contains start/control1 and `uConnector[1]` control2/end:

```glsl
uniform vec4 uRect;
uniform vec2 uResolution;
uniform float uTime;
uniform vec3 uAccent;
uniform float uPhase;
uniform float uIntensity;
uniform vec2 uState;
uniform float uEventAge;
uniform int uKind;
uniform int uEffect;
uniform vec4 uConnector[2];

float roundedBox(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - b + vec2(r);
  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}
float segmentDistance(vec2 p, vec2 a, vec2 b) {
  vec2 pa = p - a, ba = b - a;
  float h = clamp(dot(pa, ba) / max(dot(ba, ba), 0.001), 0.0, 1.0);
  return length(pa - ba * h);
}
float frameMask(vec2 p) {
  vec2 halfSize = uRect.zw * 0.5;
  float outer = 1.0 - smoothstep(0.0, 1.0, roundedBox(p - halfSize, halfSize - vec2(1.0), 5.0));
  float inner = 1.0 - smoothstep(0.0, 1.0, roundedBox(p - halfSize, halfSize - vec2(6.0), 3.0));
  float border = max(outer - inner, 0.0);
  vec2 cornerDistance = min(min(p, uRect.zw - p), vec2(8.0));
  float corners = 1.0 - smoothstep(5.0, 8.0, length(cornerDistance));
  float seams = step(0.94, fract((p.x + p.y) / 40.0)) * border * 0.45;
  return clamp(border + corners + seams, 0.0, 1.0);
}
vec2 connectorField(vec2 page) {
  vec2 a = uConnector[0].xy, b = uConnector[0].zw;
  vec2 c = uConnector[1].xy, d = uConnector[1].zw;
  vec2 previous = a;
  float best = 100000.0, progress = 0.0;
  for (int i = 1; i <= 12; i++) {
    float t = float(i) / 12.0, s = 1.0 - t;
    vec2 point = s*s*s*a + 3.0*s*s*t*b + 3.0*s*t*t*c + t*t*t*d;
    float distance = segmentDistance(page, previous, point);
    if (distance < best) { best = distance; progress = t; }
    previous = point;
  }
  return vec2(best, progress);
}
```

Use this `main` after the seven material functions. Frame blocks occupy only the border; icons use the same modular rim at lower alpha, numbers/labels get only an underline, and connectors use the cubic field:

```glsl
void main() {
  vec2 page = vec2(gl_FragCoord.x, uResolution.y - gl_FragCoord.y);
  vec2 p = page - uRect.xy;
  vec2 uv = p / max(uRect.zw, vec2(1.0));
  float material = humanMaterial(uv, uTime, uPhase);
  if (uEffect == 1) material = reglaneMaterial(uv, uTime, uPhase);
  else if (uEffect == 2) material = ksiMaterial(uv, uTime, uPhase);
  else if (uEffect == 3) material = mornMaterial(uv, uTime, uPhase);
  else if (uEffect == 4) material = tikhieMaterial(uv, uTime, uPhase);
  else if (uEffect == 5) material = kovanyeMaterial(uv, uTime, uPhase);
  else if (uEffect == 6) material = classicMaterial(uv, uTime, uPhase);
  float mask = frameMask(p), flow = uv.x;
  if (uKind == 1) mask *= 0.55;
  else if (uKind == 2) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w + 1.0))) * 0.35;
  else if (uKind == 3) mask = (1.0 - smoothstep(0.0, 2.0, abs(p.y - uRect.w))) * step(p.x, min(64.0, uRect.z)) * 0.45;
  else if (uKind == 4) {
    vec2 field = connectorField(page);
    mask = 1.0 - smoothstep(1.0, 3.0, field.x);
    flow = field.y;
  }
  float event = uEventAge < 1.6 ? exp(-max(uEventAge, 0.0) * 5.0) : 0.0;
  float head = pow(max(0.0, 1.0 - abs(fract(flow - uTime * 0.7 + uPhase) - 0.5) * 2.0), 14.0);
  float alpha = mask * (material + head * 0.18 + event * 0.45) * uIntensity;
  outColor = vec4(uAccent, clamp(alpha, 0.0, uIntensity * 1.5));
}
```

- [ ] **Step 5: Run tests and commit**

```bash
node --test prototypes/tests/b8-race-animation-model.test.cjs prototypes/tests/b8-race-shaders.test.cjs
node --test prototypes/tests/*.test.cjs
git add ui-web/prototypes/b8-race-animation-model.cjs ui-web/prototypes/b8-race-shaders.cjs ui-web/prototypes/tests/b8-race-animation-model.test.cjs ui-web/prototypes/tests/b8-race-shaders.test.cjs
git commit -m "Add B8 racial animation model and shaders"
```

Expected: all tests PASS before commit.

---

### Task 3: WebGL2 renderer с модульной геометрией

**Files:**
- Create: `ui-web/prototypes/b8-webgl-renderer.cjs`
- Test: `ui-web/e2e/b8-race-webgl.spec.ts`

**Interfaces:**
- Consumes: `B8RaceShaders`, `KIND_IDS`, `EFFECT_IDS`.
- Produces: `B8WebGLRenderer.create({canvas,onError})` returning `{resize(width,height,dpr),render(frame),dispose(),diagnostics()}`.
- `frame` is `{time:number,regions:Array<Region>}`; `Region` is `{id,x,y,width,height,kind,effect,color:[number,number,number],phase,intensity,hover,open,eventAge,connector?:[number,number,number,number,number,number,number,number]}`.
- Coordinates are CSS pixels relative to `.frame`, top-left origin; renderer performs the WebGL Y conversion.

- [ ] **Step 1: Write failing browser compile and draw test**

Create `b8-race-webgl.spec.ts`:

```ts
import { expect, test } from '@playwright/test'
const prototype = '/prototypes/city-command-center-v8.html'

test('WebGL renderer compiles links and draws every race without GL errors', async ({ page }) => {
  await page.goto(prototype)
  const result = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    const renderer = (window as any).B8WebGLRenderer.create({ canvas, onError: String })
    renderer.resize(320, 180, 1)
    const regions = Object.entries((window as any).B8RaceAnimationModel.EFFECT_IDS).map(([motion, effect], index) => ({
      id: motion, x: index * 42, y: 10, width: 38, height: 80, kind: 0,
      effect, color: [0.5, 0.8, 0.4], phase: index / 7, intensity: 0.16,
      hover: 0, open: 0, eventAge: 99,
    }))
    renderer.render({ time: 1.25, regions })
    const diagnostics = renderer.diagnostics()
    renderer.dispose()
    return diagnostics
  })
  expect(result.programLinked).toBe(true)
  expect(result.glError).toBe(0)
  expect(result.drawCalls).toBe(7)
})
```

Load `b8-race-animation-model.cjs`, `b8-race-shaders.cjs` and `b8-webgl-renderer.cjs` from the HTML head in that order before running RED.

- [ ] **Step 2: Run test to verify RED**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "compiles links"
```

Expected: FAIL because `B8WebGLRenderer` is undefined.

- [ ] **Step 3: Implement compile/link, shared geometry and region rendering**

Create `b8-webgl-renderer.cjs` with a UMD factory. Use this compile helper and fail before animation starts:

```js
function compile(gl, type, source) {
  const shader = gl.createShader(type)
  gl.shaderSource(shader, source)
  gl.compileShader(shader)
  if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
    const log = gl.getShaderInfoLog(shader)
    gl.deleteShader(shader)
    throw new Error(`B8 shader compile: ${log}`)
  }
  return shader
}
```

`create` obtains `webgl2` with `{alpha:true,premultipliedAlpha:false,antialias:false,powerPreference:'low-power'}`. Link both sources, cache all uniform locations, create one empty VAO, enable `SRC_ALPHA, ONE_MINUS_SRC_ALPHA`, and render the fullscreen triangle with `gl.drawArrays(gl.TRIANGLES,0,3)` once per visible region.

For each region:

```js
const x = Math.max(0, Math.floor(region.x * dpr))
const y = Math.max(0, Math.floor((height - region.y - region.height) * dpr))
const w = Math.min(canvas.width - x, Math.ceil(region.width * dpr))
const h = Math.min(canvas.height - y, Math.ceil(region.height * dpr))
if (w <= 0 || h <= 0 || region.effect < 0) continue
gl.scissor(x, y, w, h)
gl.uniform4f(uniforms.uRect, region.x, region.y, region.width, region.height)
gl.uniform2f(uniforms.uResolution, width, height)
gl.uniform1f(uniforms.uTime, frame.time)
gl.uniform3fv(uniforms.uAccent, region.color)
gl.uniform1f(uniforms.uPhase, region.phase)
gl.uniform1f(uniforms.uIntensity, Math.min(0.18, region.intensity * (1 + region.hover * 0.5 + region.open * 0.5)))
gl.uniform2f(uniforms.uState, region.hover, region.open)
gl.uniform1f(uniforms.uEventAge, region.eventAge)
gl.uniform1i(uniforms.uKind, region.kind)
gl.uniform1i(uniforms.uEffect, region.effect)
gl.uniform4fv(uniforms.uConnector, region.connector || ZERO_CONNECTOR)
gl.drawArrays(gl.TRIANGLES, 0, 3)
drawCalls += 1
```

Use two `vec4 uConnector[2]` uniforms if required by the shader signature; the JS public connector tuple remains start, control1, control2, end. `resize` clamps DPR to `Math.min(1.5,Math.max(1,dpr))`, updates backing size only when changed and returns the effective DPR. `diagnostics()` returns `{programLinked,glError,drawCalls,dpr}`. `dispose()` deletes program, shaders/VAO and clears the canvas without removing the DOM element.

- [ ] **Step 4: Run browser test and commit**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "compiles links"
git add ui-web/prototypes/city-command-center-v8.html ui-web/prototypes/b8-webgl-renderer.cjs ui-web/e2e/b8-race-webgl.spec.ts
git commit -m "Add modular B8 WebGL region renderer"
```

Expected: compile/link PASS, seven draw calls and `glError===0`.

---

### Task 4: DOM-адаптер, модульные рамки и настройка

**Files:**
- Create: `ui-web/prototypes/b8-race-animation.cjs`
- Modify: `ui-web/prototypes/city-command-center-v8.html:7-12,20-60,370-415,1127-1131`
- Test: `ui-web/e2e/b8-race-webgl.spec.ts`
- Modify: `ui-web/e2e/b8-ui-settings.spec.ts`

**Interfaces:**
- Produces: `B8RaceAnimation.create({root,frame,getConfig})` returning `{sync(),invalidate(),pulse(id),renderAt(seconds),debug(),destroy()}`.
- Produces: global `window.b8RaceAnimation` after DOM exists.
- Consumes: `data-hud-motion`, `data-race-animation`, existing selectors and `B8WebGLRenderer`.
- Produces settings control: `[data-setting="race-animation"]` using `changeB8Appearance('raceAnimation',this.checked)`.

- [ ] **Step 1: Write failing lifecycle and settings tests**

Append to `b8-race-webgl.spec.ts`:

```ts
test('race animation is off by default and one transparent layer collects modular regions', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await expect(page.locator('html')).toHaveAttribute('data-race-animation', 'true')
  const debug = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  expect(debug.rafActive).toBe(true)
  expect(debug.dpr).toBeLessThanOrEqual(1.5)
  expect(debug.regionCount).toBeGreaterThan(8)
  expect(await page.locator('.b8-race-animation-canvas').evaluate(el => getComputedStyle(el).pointerEvents)).toBe('none')
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().openPanels)).toBe(1)
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-setting="race-animation"]')).toBeVisible()
  await page.locator('[data-setting="race-animation"] input').uncheck()
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).rafActive).toBe(false)
})
```

Append a reload assertion to `b8-ui-settings.spec.ts`: enable `raceAnimation`, reload, open settings and expect the checkbox checked; disable it and expect no Canvas.

- [ ] **Step 2: Run tests to verify RED**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "off by default"
npx playwright test e2e/b8-ui-settings.spec.ts --grep "race animation"
```

Expected: FAIL because controller, Canvas and setting do not exist.

- [ ] **Step 3: Implement cached region collection and lifecycle**

Load `b8-race-animation.cjs` after the renderer. Create one controller after the DOM is parsed and call `sync()` from `refreshB8UI()` after `refreshB8Palette()`.

Use these selector mappings, filtering by `getClientRects().length` and nonzero bounds:

```js
const REGION_SELECTORS = [
  ['frame', '.city-bottom, .city-bottom>[data-hud-module], .city-dock, .popover:not(.hidden)'],
  ['icon', '.city-bottom .utility.icon-button, .module-icon, .npc-avatar'],
  ['number', '.resources b, .facts b, .service-stat b, .segment-stat b'],
  ['label', '.eyebrow, .system span, .blueprint-label'],
]
```

Each region id is `kind:index:stableDomKey`, where stableDomKey is existing `data-utility`, `data-hud-module`, `data-panel-id`, `data-building` or selector plus index. `stablePhase(id)` supplies phase. Read accent once per invalidation from `getComputedStyle(root).getPropertyValue('--accent-rgb')` and convert three integer channels to `[0..1]`.

Controller creates/removes `.b8-race-animation-canvas` only on allowed-state transitions. CSS is exactly:

```css
.b8-race-animation-canvas{position:absolute;z-index:40;inset:0;width:100%;height:100%;pointer-events:none}
```

Use one `ResizeObserver` for `.frame` and currently collected elements, one capturing scroll listener, `visibilitychange`, and explicit `invalidate()` from existing open/close/layout functions. Do not query selectors in the frame loop. Reuse region objects by id in a `Map`; remove missing ids only during invalidation.

`sync()` reads `getConfig().appearance`, actual root datasets and calls `shouldAnimate`. Off/reduced/off-motion cancels RAF and removes Canvas. On creates one Canvas/renderer and starts one RAF. Draw at 30 fps normally and 60 fps for 800 ms after `pulse`. `renderAt(seconds)` synchronously renders cached regions with `eventAge` derived from stored pulse times for deterministic browser screenshots.

`debug()` returns `{active,rafActive,regionCount,openPanels,dpr,drawCalls,frameCount,lastError}`; no game state is exposed or changed.

- [ ] **Step 4: Add the setting and integration hooks**

Insert immediately after `${appearanceSetting('motion')}` in `settingsPanel()`:

```js
<label class="settings-row" data-setting="race-animation"><span>Живой расовый интерфейс<small>Постоянные материальные эффекты и модульные рамки · WebGL</small></span><input class="settings-check" type="checkbox" ${b8UiConfig().appearance.raceAnimation ? 'checked' : ''} onchange="changeB8Appearance('raceAnimation',this.checked)"></label>
```

Call `b8RaceAnimation.invalidate()` after `setCityActive` updates the path, at the end of panel open/close, and after HUD layout rendering. Guard with `window.b8RaceAnimation?.` because scripts initialize before the controller. Existing commands remain before/after the decorative call exactly as written; no handler waits for rendering.

- [ ] **Step 5: Run tests and commit**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "off by default"
npx playwright test e2e/b8-ui-settings.spec.ts
node --test prototypes/tests/*.test.cjs
git add ui-web/prototypes/b8-race-animation.cjs ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-race-webgl.spec.ts ui-web/e2e/b8-ui-settings.spec.ts
git commit -m "Integrate racial WebGL frames into B8 settings"
```

Expected: all focused tests PASS; off state has zero Canvas and zero active RAF.

---

### Task 5: Расовые connectors, события и визуальная матрица

**Files:**
- Modify: `ui-web/prototypes/b8-race-shaders.cjs`
- Modify: `ui-web/prototypes/b8-race-animation.cjs`
- Modify: `ui-web/prototypes/city-command-center-v8.html:1523-1560`
- Test: `ui-web/e2e/b8-race-webgl.spec.ts`

**Interfaces:**
- Consumes: existing `#city-connector-path` cubic `d`, `data-active` and `#city-connector-target` transform.
- Produces: connector region with `kind=KIND_IDS.connector` and eight CSS-pixel coordinates.
- Produces: deterministic `renderAt(seconds)` visual matrix for all effects.

- [ ] **Step 1: Write failing connector and race distinction tests**

Append:

```ts
test('connector follows the existing building path and all races have distinct frames', async ({ page }) => {
  const signatures = new Set<string>()
  for (const race of ['human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green']) {
    await page.goto(prototype)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { motion: raceId, raceAnimation: true },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.evaluate(() => (window as any).setCityActive('bar'))
    await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().connectorCount)).toBe(1)
    const signature = await page.evaluate(() => {
      ;(window as any).b8RaceAnimation.renderAt(2.5)
      return document.querySelector('.b8-race-animation-canvas').toDataURL()
    })
    expect(signature.length).toBeGreaterThan(1000)
    signatures.add(signature)
    await page.screenshot({ path: `test-results/visual/b8-webgl-${race}-city.png`, fullPage: true })
  }
  expect(signatures.size).toBe(7)
})
```

Add `connectorCount` to `debug()`. The test also verifies that mixed palette/frame/motion continues to select the shader by `data-hud-motion`.

- [ ] **Step 2: Run test to verify RED**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "connector follows"
```

Expected: FAIL because connector region/debug count is absent or shader output is incomplete.

- [ ] **Step 3: Implement cubic connector collection and event pulses**

Parse only the path form already emitted by `setCityActive`:

```js
function cubicFromPath(path) {
  const values = path.getAttribute('d').match(/-?\d+(?:\.\d+)?/g)?.map(Number) || []
  return values.length === 8 ? values : null
}
```

Create the connector region only when `.city-connector.visible` has `data-active`; compute its bounding rectangle from the four points with a 28 px margin and store all eight coordinates relative to `.frame`. The existing SVG remains visible as fallback. Add target effects in shader rather than replacing SVG rings.

On pointer/focus/click use event delegation on `.frame`; update only matching cached region `hover` and `eventAge` fields and call `pulse(id)`. Panel/connector invalidation occurs after existing state changes. Do not add document-wide per-frame queries.

Add this exact connector material dispatcher and call it inside the `uKind==4` branch with `material=racialConnector(uEffect,field,page,uTime,uPhase)`:

```glsl
float racialConnector(int effect, vec2 field, vec2 page, float t, float phase) {
  float cycle = fract(t * 0.7 + phase);
  float head = pow(max(0.0, 1.0 - abs(field.y - cycle)), 12.0);
  vec2 targetDelta = page - uConnector[1].zw;
  float target = length(targetDelta);
  float seal = 1.0 - smoothstep(7.0, 10.0, abs(target - 8.0));
  if (effect == 0) {
    float bits = step(0.55, fract(field.y * 18.0 - t * 4.0 + phase));
    return 0.16 + bits * 0.24 + head * 0.55;
  }
  if (effect == 1) {
    float written = step(field.y, fract(t * 0.22 + phase));
    return 0.10 + written * 0.34 + seal * (0.24 + 0.06 * sin(t * 1.2));
  }
  if (effect == 2) {
    float drops = pow(max(0.0, sin((field.y - t * 0.55 + phase) * 18.8495)), 10.0);
    float drip = (1.0 - smoothstep(0.0, 14.0, target)) * (0.5 + 0.5 * sin(t * 2.0));
    return 0.18 + drops * 0.58 + drip * 0.22;
  }
  if (effect == 3) {
    float nodes = pow(max(0.0, sin((field.y * 5.0 - t * 0.8 + phase) * 6.28318)), 12.0);
    float bud = (1.0 - smoothstep(3.0, 12.0, target)) * (0.5 + 0.5 * sin(t * 0.65));
    return 0.12 + nodes * 0.48 + bud * 0.28;
  }
  if (effect == 4) {
    float angle = atan(targetDelta.y, targetDelta.x);
    float vortex = (1.0 - smoothstep(2.0, 13.0, target)) * sin(angle * 3.0 + t * 1.8);
    return 0.12 + head * 0.25 + vortex * 0.18;
  }
  if (effect == 5) {
    float hot = pow(max(0.0, 1.0 - abs(field.y - cycle)), 20.0);
    float spark = step(0.992, fract(sin(dot(floor(page * 0.4 + t), vec2(12.9898, 78.233))) * 43758.5453));
    return 0.12 + hot * 0.66 + spark * seal * 0.35;
  }
  return 0.14 + head * 0.22 + seal * 0.10;
}
```

Event age is clamped by the existing `main` branch to the interval `[0,1.6)`; values `>=1.6` contribute zero additional alpha. The connector stays an accent over the existing SVG rather than a replacement for it.

- [ ] **Step 4: Run visual matrix and inspect screenshots**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "connector follows"
```

Expected: PASS with seven different signatures and one connector. Open every generated screenshot; check material identity, small modular frame blocks, readable text and absence of opaque overlays. Adjust only central material constants if a race is indistinct or too loud, then rerun the same test.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/b8-race-shaders.cjs ui-web/prototypes/b8-race-animation.cjs ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-race-webgl.spec.ts
git commit -m "Add racial connector flows and living frame materials"
```

---

### Task 6: Fallback, производительность и полный регресс

**Files:**
- Modify: `ui-web/prototypes/b8-webgl-renderer.cjs`
- Modify: `ui-web/prototypes/b8-race-animation.cjs`
- Test: `ui-web/e2e/b8-race-webgl.spec.ts`

**Interfaces:**
- Consumes: `webglcontextlost`, `webglcontextrestored`, `document.hidden`, existing reduced-motion resolution.
- Produces: safe no-WebGL/static fallback and idempotent start/stop/destroy.

- [ ] **Step 1: Write failing robustness tests**

Append tests with these exact scenarios and assertions:

```ts
test('reduced motion off motion and context loss preserve static B8 and input', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await page.evaluate(() => {
    const canvas = document.querySelector('.b8-race-animation-canvas')
    canvas.getContext('webgl2').getExtension('WEBGL_lose_context').loseContext()
  })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toBeHidden()
})

test('repeated toggles create no duplicate canvas observers or animation loops', async ({ page }) => {
  await page.goto(prototype)
  for (let index = 0; index < 6; index += 1) {
    await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
    await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: false } }))
  }
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  const first = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  await page.waitForTimeout(1200)
  const second = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  expect(second.frameCount).toBeGreaterThan(first.frameCount)
  expect(second.frameCount - first.frameCount).toBeLessThanOrEqual(45)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).rafActive).toBe(false)
})
```

Add a no-WebGL2 variant using `page.addInitScript` to return `null` only for `webgl2` from `HTMLCanvasElement.prototype.getContext`; assert zero animation Canvas, working settings and building controls.

- [ ] **Step 2: Run tests to verify RED**

```bash
npx playwright test e2e/b8-race-webgl.spec.ts --grep "reduced motion|repeated toggles|no WebGL2"
```

Expected: FAIL on any missing media listener, context recovery or idempotent lifecycle behavior.

- [ ] **Step 3: Implement bounded recovery and cleanup**

In controller:

- listen to `matchMedia('(prefers-reduced-motion: reduce)').change` and call `sync()`;
- on `webglcontextlost`, call `event.preventDefault()`, cancel RAF, mark renderer unavailable and remove Canvas while retaining controller;
- on `webglcontextrestored`, dispose old resources, call `sync()` and create one fresh renderer only when allowed;
- on `document.hidden`, cancel RAF; on visible, reset last draw timestamp and resume if allowed;
- catch context/shader creation errors into `lastError` and leave static B8; do not throw into B8 handlers;
- `destroy()` disconnects ResizeObserver/media/scroll/visibility listeners, cancels RAF, disposes renderer and removes Canvas; repeated calls are no-ops.

Do not automatically re-enable `raceAnimation` after the user turned it off. No retry loop for unsupported WebGL2; a later explicit `sync()` may try once after a settings change.

- [ ] **Step 4: Run focused and complete regression**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-race-webgl.spec.ts
node --test prototypes/tests/*.test.cjs
npm test
npm run test:server
npm run test:e2e
git diff --check
```

Expected: all PASS. Record fresh totals from command output rather than copying older counts.

- [ ] **Step 5: Perform visual and interaction acceptance**

Inspect fresh screenshots for all seven effects in city and open-panel states, mixed `palette=morn,frame=ksi,motion=kovanye`, classic-green and reduced-motion at 1440 × 900 and 1280 × 800; additionally inspect social/settings at 390 × 844. Verify editor drag/drop, building tooltip, connector, NPC placement, settings scroll and city/space transitions. Stop every temporary Vite/renderer process after acceptance.

- [ ] **Step 6: Commit final robustness and verification changes**

```bash
git add ui-web/prototypes/b8-webgl-renderer.cjs ui-web/prototypes/b8-race-animation.cjs ui-web/e2e/b8-race-webgl.spec.ts
git commit -m "Harden B8 racial animation lifecycle"
git status --short --branch
```

Expected: clean working tree after commit. Report exact test totals, commit id, visual limitations and the canonical B8 preview URL. Live UI migration remains out of scope until owner approval.
