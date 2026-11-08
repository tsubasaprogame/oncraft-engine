# B8 Editor Mode Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a session-only editor mode to B8 settings and restrict city-anchor binding and NPC right-drag placement to that mode.

**Architecture:** Reuse the existing B8 scene, storage keys and editing handlers. A small `b8EditorMode` flag controls a settings toggle and floating exit bar; existing handlers return before mutation unless the flag is enabled.

**Tech Stack:** Standalone HTML/CSS/JavaScript, Playwright, existing Node test runner.

## Global Constraints

- Modify only `ui-web/prototypes/city-command-center-v8.html` and its browser tests.
- Do not change live UI, game rules, CoreLib, the stand, Render API or Save Format v1.
- Do not create another prototype or duplicate city/social scenes.
- Preserve existing position storage keys and their formats.
- Editor mode is session-only and is not included in B8UI overrides.
- Use semantic palette variables for all new colors.

---

### Task 1: Settings Tab and Editor Mode Controller

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html` — settings styles/markup/functions and editor status bar.
- Create: `ui-web/e2e/b8-editor-mode.spec.ts`.
- Modify: `ui-web/e2e/hud-b8.spec.ts:337-354` — expected settings tab count.

**Interfaces:**
- Consumes: existing `openBuilding('settings')`, `closeBuilding()`, `switchSettingsTab(id)` and `cancelCityBinding()`.
- Produces: `setB8EditorMode(enabled: boolean): void`, session flag `b8EditorMode`, `#editor-mode-bar`, `[data-editor-toggle]` and `[data-settings-tab="editor"]`.

- [ ] **Step 1: Write the failing lifecycle test**

Create `ui-web/e2e/b8-editor-mode.spec.ts` with:

```ts
import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function openEditorSettings(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
}

async function enableEditor(page: Page) {
  await openEditorSettings(page)
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
}

test('settings enable and disable a session editor without changing view mode', async ({ page }) => {
  await page.goto(prototype)
  await openEditorSettings(page)
  await expect(page.locator('[data-settings-tab]')).toHaveCount(4)
  const before = await page.evaluate(() => (window as any).eval('viewMode'))
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#popover')).toBeHidden()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
  expect(await page.evaluate(() => (window as any).eval('viewMode'))).toBe(before)

  await openEditorSettings(page)
  await expect(page.locator('[data-editor-toggle]')).toHaveText('Выключить режим редактора')
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeHidden()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'settings')
})

test('editor bar stays inside desktop and mobile viewports', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await enableEditor(page)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    const bar = (await page.locator('#editor-mode-bar').boundingBox())!
    expect(bar.x).toBeGreaterThanOrEqual(0)
    expect(bar.x + bar.width).toBeLessThanOrEqual(viewport.width)
    await page.screenshot({ path: `test-results/visual/b8-editor-${viewport.width}.png`, fullPage: true, animations: 'disabled' })
    await page.getByRole('button', { name: 'Завершить', exact: true }).click()
    await expect(page.locator('#editor-mode-bar')).toBeHidden()
  }
})
```

Update the settings test in `hud-b8.spec.ts` to expect four tabs and one editor control:

```ts
await expect(page.locator('[data-settings-tab]')).toHaveCount(4)
await page.locator('[data-settings-tab="editor"]').click()
await expect(page.locator('#settings-editor [data-setting="editor-mode"]')).toHaveCount(1)
```

- [ ] **Step 2: Run the tests to verify the new behavior is absent**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-editor-mode.spec.ts e2e/hud-b8.spec.ts -g "session editor|editor bar|minimal static settings"
```

Expected: FAIL because the editor tab and editor bar do not exist.

- [ ] **Step 3: Implement the tab, status bar and controller**

Add semantic CSS:

```css
.editor-mode-bar{position:absolute;z-index:35;top:12px;right:16px;display:flex;max-width:calc(100% - 32px);align-items:center;gap:18px;padding:9px 10px 9px 13px;border:1px solid var(--accent);background:color-mix(in srgb,var(--panel) 94%,transparent);box-shadow:0 8px 30px rgb(0 0 0/.28);color:var(--ink)}
.editor-mode-bar small{display:block;margin-top:3px;color:var(--ui-text-soft);font-size:8px;line-height:1.4}
.editor-mode-bar button{padding:7px 10px;border:1px solid var(--line);background:var(--panel-raised);color:var(--accent);cursor:pointer;font-size:9px;white-space:nowrap}
@media(max-width:720px){.editor-mode-bar{top:8px;right:8px;left:8px;max-width:none;justify-content:space-between;gap:10px}}
```

Add next to the radial menu:

```html
<div id="editor-mode-bar" class="editor-mode-bar hidden" role="region" aria-label="Режим редактора">
  <span><b>Режим редактора</b><small>ПКМ — привязка зданий и перемещение персонажей</small></span>
  <button type="button" onclick="setB8EditorMode(false)">Завершить</button>
</div>
```

Before `settingsPanel()` add:

```js
let b8EditorMode=false,settingsActiveTab='general';
function setB8EditorMode(enabled){
 b8EditorMode=Boolean(enabled);
 document.documentElement.dataset.editorMode=String(b8EditorMode);
 document.getElementById('editor-mode-bar').classList.toggle('hidden',!b8EditorMode);
 if(!b8EditorMode)cancelCityBinding();
 const toggle=panel.querySelector('[data-editor-toggle]');
 if(toggle)toggle.textContent=b8EditorMode?'Выключить режим редактора':'Включить режим редактора';
 if(b8EditorMode&&panel.dataset.panelId==='settings')closeBuilding();
}
```

Make `settingsPanel()` derive active tab/section classes from `settingsActiveTab`; add the fourth button:

```html
<button class="settings-tab ${settingsActiveTab==='editor'?'active':''}" data-settings-tab="editor" onclick="switchSettingsTab('editor')">Редактор</button>
```

Add this section beside general/graphics/audio:

```html
<section class="settings-section ${settingsActiveTab==='editor'?'':'hidden'}" id="settings-editor">
 <h3>Режим редактора</h3>
 <p class="settings-intro">Изменение точек зданий и положения персонажей доступно только после включения.</p>
 <div class="settings-row" data-setting="editor-mode"><span>Редактирование компоновки<small>ПКМ по кнопке и панораме — точка здания. Правое перетаскивание — персонаж.</small></span><button class="service-button" data-editor-toggle onclick="setB8EditorMode(!b8EditorMode)">${b8EditorMode?'Выключить режим редактора':'Включить режим редактора'}</button></div>
</section>
```

Update `switchSettingsTab`:

```js
function switchSettingsTab(id){
 settingsActiveTab=id;
 document.querySelectorAll('.settings-section').forEach(section=>section.classList.toggle('hidden',section.id!=='settings-'+id));
 document.querySelectorAll('[data-settings-tab]').forEach(button=>button.classList.toggle('active',button.dataset.settingsTab===id));
}
```

- [ ] **Step 4: Run the focused tests**

Run:

```bash
npx playwright test e2e/b8-editor-mode.spec.ts e2e/hud-b8.spec.ts -g "session editor|editor bar|minimal static settings"
```

Expected: 3 PASS.

- [ ] **Step 5: Commit the controller**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-editor-mode.spec.ts ui-web/e2e/hud-b8.spec.ts
git commit -m "Add B8 editor mode controls"
```

### Task 2: Gate Existing Editing and Migrate Regression Tests

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html:908-926,1156-1166,1195-1201`.
- Modify: `ui-web/e2e/b8-editor-mode.spec.ts`.
- Modify: `ui-web/e2e/b8-building-toggle.spec.ts`.
- Modify: `ui-web/e2e/b8-layered-social-scenes.spec.ts`.

**Interfaces:**
- Consumes: `b8EditorMode` and `setB8EditorMode()` from Task 1.
- Produces: no new runtime API; existing `beginCityBinding()`, `bindCityBuilding()` and `startSocialPlacementDrag()` are no-ops outside editor mode.

- [ ] **Step 1: Add failing protection tests**

Append to `b8-editor-mode.spec.ts`:

```ts
test('ordinary mode never writes city or NPC placement overrides', async ({ page }) => {
  await page.goto(prototype)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()

  await page.locator('[data-building="bar"]').click()
  const hotspot = page.locator('[data-social-npc="tirk"]')
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + 40, box.y + box.height / 2 + 20, { steps: 5 })
  await page.mouse.up({ button: 'right' })
  expect(await page.evaluate(() => localStorage.getItem('b8:bar-npc-overrides:v1'))).toBeNull()
})

test('leaving editor cancels an unfinished city binding', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).toHaveAttribute('data-binding', 'true')
  await page.getByRole('button', { name: 'Завершить', exact: true }).click()
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()
})
```

- [ ] **Step 2: Run protection tests to verify the old unguarded behavior fails**

Run:

```bash
npx playwright test e2e/b8-editor-mode.spec.ts -g "ordinary mode|unfinished city"
```

Expected: FAIL because ordinary mode still starts binding and writes NPC overrides.

- [ ] **Step 3: Add the minimal guards**

Use these guards while continuing to suppress the browser menu:

```js
function beginCityBinding(id){
 if(!b8EditorMode)return;
 if(!document.querySelector(`.city-hotspot[data-hotspot="${id}"]`))return;
 cancelCityBinding();cityBindingBuilding=id;const button=document.querySelector(`.city-dock [data-building="${id}"]`);button.dataset.binding='true';
 showToast('Привязка: нажмите правой кнопкой на здание на панораме · Esc отменяет');
}
function bindCityBuilding(event){
 event.preventDefault();
 if(!b8EditorMode||!cityBindingBuilding||event.target.closest('.city-dock'))return;
 const scene=document.getElementById('city-scene'),rect=scene.getBoundingClientRect(),id=cityBindingBuilding;
 const anchor={x:Math.max(.02,Math.min(.98,(event.clientX-rect.left)/rect.width)),y:Math.max(.02,Math.min(.98,(event.clientY-rect.top)/rect.height))};
 const anchors=cityAnchors();anchors[id]=anchor;localStorage.setItem(cityAnchorKey,JSON.stringify(anchors));applyCityAnchor(id,anchor);cancelCityBinding();setCityActive(id);
 showToast('Точка здания сохранена · ПКМ по кнопке позволяет изменить её');
}
```

Change the building listener and NPC drag entry:

```js
if(element.classList.contains('building'))element.addEventListener('contextmenu',event=>{event.preventDefault();if(b8EditorMode)beginCityBinding(id);});
```

```js
function startSocialPlacementDrag(event,sceneId,npcId){
 if(!b8EditorMode||event.button!==2||!['archive','bar'].includes(sceneId))return;
 event.preventDefault();event.stopPropagation();
 const npc=socialScenes[sceneId].npcs.find(item=>item.id===npcId),stage=event.currentTarget.closest('.social-stage');
 if(!npc||!stage)return;
 const bounds=stage.getBoundingClientRect(),pointerX=(event.clientX-bounds.left)/bounds.width*100,pointerY=(event.clientY-bounds.top)/bounds.height*100,offsetX=pointerX-npc.x,offsetY=pointerY-npc.y;
 const move=moveEvent=>{
  const x=(moveEvent.clientX-bounds.left)/bounds.width*100,y=(moveEvent.clientY-bounds.top)/bounds.height*100;
  npc.x=Math.max(0,Math.min(100-npc.w,x-offsetX));npc.y=Math.max(0,Math.min(100-npc.h,y-offsetY));
  updateSocialNpcPosition(npc);
 };
 const finish=()=>{
  window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',finish);window.removeEventListener('pointercancel',finish);
  const key=sceneId==='archive'?governmentPositionKey:barPositionKey,overrideId=sceneId==='archive'?npc.placement:npc.id,overrides=positionOverrides(key);
  overrides[overrideId]={x:npc.x,y:npc.y};
  try{localStorage.setItem(key,JSON.stringify(overrides));}catch{}
  showToast(`${npc.name} · ${overrideId} · x ${npc.x.toFixed(1)} · y ${npc.y.toFixed(1)} · сохранено`);
 };
 window.addEventListener('pointermove',move);window.addEventListener('pointerup',finish);window.addEventListener('pointercancel',finish);
}
```

- [ ] **Step 4: Enable the editor in pre-existing editing tests**

In `b8-building-toggle.spec.ts` add the UI helper:

```ts
async function enableEditor(page: import('@playwright/test').Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
}
```

Call `await enableEditor(page)` after `page.goto()` only in the three tests that right-click a building: Ksi custom anchor, residents anchor and full hitbox. Do not enable it after reload; those portions only verify persisted rendering.

In `b8-layered-social-scenes.spec.ts` add the same helper and call it before opening the bar or government panel in the two right-drag tests.

- [ ] **Step 5: Run all editing and settings tests**

Run:

```bash
npx playwright test e2e/b8-editor-mode.spec.ts e2e/b8-building-toggle.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-ui-settings.spec.ts e2e/hud-b8.spec.ts -g "editor|ordinary mode|unfinished city|right-clicking|residents support|manually bound|right drag|minimal static settings|hot apply|JSON round trip"
```

Expected: all selected tests PASS, 0 failures.

- [ ] **Step 6: Commit the gated editing behavior**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-editor-mode.spec.ts ui-web/e2e/b8-building-toggle.spec.ts ui-web/e2e/b8-layered-social-scenes.spec.ts
git commit -m "Restrict B8 placement editing to editor mode"
```

### Task 3: Full Regression and Visual Acceptance

**Files:**
- Verify: all Task 1–2 files.
- Review: `ui-web/test-results/visual/b8-editor-1440.png` and `b8-editor-390.png`.

**Interfaces:**
- Consumes: complete editor mode and existing B8UI behavior.
- Produces: verified implementation; no new runtime API.

- [ ] **Step 1: Run all prototype unit tests**

Run from `ui-web`:

```bash
node --test prototypes/tests/*.test.cjs
```

Expected: 17 tests, 17 pass, 0 fail.

- [ ] **Step 2: Run the complete browser suite**

Run:

```bash
npm run test:e2e
```

Expected: all tests pass, 0 failed; record the fresh count rather than assuming the previous 115.

- [ ] **Step 3: Inspect screenshots and repository state**

Check both editor screenshots are below 3 MB before opening them. Verify the bar stays within the viewport, uses the active palette and does not cover the bottom navigation. Then run from the repository root:

```bash
git diff --check && git status --short && git log -4 --oneline
```

Expected: no diff-check errors and no uncommitted source files. If visual review finds a defect, fix it in B8, repeat focused and full checks, and commit only that fix.

### Task 4: Contextual Reset Without Changing the Player View

**Files:**
- Modify: `ui-web/prototypes/city-command-center-v8.html` — contextual editor buttons and reset functions.
- Modify: `ui-web/e2e/b8-editor-mode.spec.ts` — reset and ordinary-view regression coverage.

**Interfaces:**
- Consumes: `b8EditorMode`, `cityBindingBuilding`, `socialState`, existing override keys and default positions.
- Produces: `resetSelectedCityAnchor(): void`, `resetSelectedSocialPosition(): void`, `refreshB8EditorControls(): void` and two editor-only buttons.

- [ ] **Step 1: Write failing reset tests**

Add helpers that bind a building and right-drag an NPC through the real UI, then add these tests:

```ts
async function bindBuilding(page: Page, id: string, x: number, y: number) {
  await page.locator(`.city-dock [data-building="${id}"]`).click({ button: 'right' })
  await page.locator('#city-scene').click({ button: 'right', position: { x, y } })
}

async function dragNpc(page: Page, id: string, dx: number, dy: number) {
  const hotspot = page.locator(`[data-social-npc="${id}"]`)
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + dx, box.y + box.height / 2 + dy, { steps: 5 })
  await page.mouse.up({ button: 'right' })
}

test('city reset restores one building and preserves other anchors', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  const hotspot = page.locator('.city-hotspot[data-hotspot="market"]')
  const original = await hotspot.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, transform: (element as HTMLElement).style.transform }))
  await bindBuilding(page, 'market', 300, 180)
  await bindBuilding(page, 'residents', 520, 240)
  await page.locator('.city-dock [data-building="market"]').click({ button: 'right' })
  await expect(page.locator('#editor-reset-building')).toBeVisible()
  await page.locator('#editor-reset-building').click()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:city-building-anchors:human:v1') || '{}'))
  expect(saved.market).toBeUndefined()
  expect(saved.residents).toBeDefined()
  expect(await hotspot.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, transform: (element as HTMLElement).style.transform }))).toEqual(original)
})

test('bar reset restores the selected NPC and preserves other positions', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="bar"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="tirk"]')
  const original = await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top }))
  await dragNpc(page, 'tirk', 40, 20)
  await dragNpc(page, 'dors', 25, 15)
  await page.locator('[data-social-npc="tirk"]').click()
  await page.locator('#editor-reset-npc').click()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:bar-npc-overrides:v1') || '{}'))
  expect(saved.tirk).toBeUndefined()
  expect(saved.dors).toBeDefined()
  expect(await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top }))).toEqual(original)
})

test('government reset preserves actor placement pose and mirroring', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0.999999 })
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="archive"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')
  const original = await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, placement: (element as HTMLElement).dataset.placement, pose: (element as HTMLElement).dataset.pose, mirrored: (element as HTMLElement).dataset.mirrored }))
  await dragNpc(page, 'iria-veres', 60, 30)
  await page.locator('[data-social-npc="iria-veres"]').click()
  await page.locator('#editor-reset-npc').click()
  expect(await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, placement: (element as HTMLElement).dataset.placement, pose: (element as HTMLElement).dataset.pose, mirrored: (element as HTMLElement).dataset.mirrored }))).toEqual(original)
})
```

Also assert in the existing lifecycle test that the editor bar is hidden before opening settings, proving that ordinary player view has no editor controls.

- [ ] **Step 2: Run reset tests before implementation**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-editor-mode.spec.ts -g "reset|ordinary player"
```

Expected: FAIL because the reset buttons and functions do not exist.

- [ ] **Step 3: Implement contextual reset**

Add hidden buttons `#editor-reset-building` and `#editor-reset-npc` to `#editor-mode-bar`. Show the building reset only for an active binding and the NPC reset only for an open bar/archive panel while `b8EditorMode` is true.

`resetSelectedCityAnchor()` deletes only `cityBindingBuilding` from the raw stored override, restores the hotspot's captured inline `left/top`, then applies the race default when one exists. Archive restoration recalculates its responsive default geometry first.

Capture bar defaults before applying stored overrides:

```js
const barDefaultPositions=Object.fromEntries(socialScenes.bar.npcs.map(npc=>[npc.id,{x:npc.x,y:npc.y}]));
```

`resetSelectedSocialPosition()` resolves the selected NPC, removes only its `npc.id` or `npc.placement` override, restores `x/y` from `barDefaultPositions` or `governmentPlaces`, and calls `updateSocialNpcPosition(npc)`. It does not change placement, sprite, pose or mirroring.

Call `refreshB8EditorControls()` after mode changes, binding cancellation/start, panel open and panel close. The controls stay hidden in ordinary mode.

- [ ] **Step 4: Run focused tests and commit**

```bash
npx playwright test e2e/b8-editor-mode.spec.ts e2e/b8-building-toggle.spec.ts e2e/b8-layered-social-scenes.spec.ts
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-editor-mode.spec.ts
git commit -m "Add contextual resets to B8 editor"
```

Expected: all focused tests PASS.

- [ ] **Step 5: Run full verification**

```bash
node --test prototypes/tests/*.test.cjs && npm run test:e2e
git diff --check && git status --short
```

Expected: all tests pass and the source tree is clean. Review fresh editor screenshots below 3 MB and confirm the ordinary player view has no editor controls.
