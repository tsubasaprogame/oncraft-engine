# Good Game UI Lab Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a separate interactive tactical UI laboratory that applies the dissertation without changing B8.

**Architecture:** One standalone HTML document owns presentation and demonstrative state. A Playwright script exercises user-visible transitions rather than duplicating game rules; screenshots provide desktop and mobile visual evidence.

**Tech Stack:** HTML, CSS, inline SVG, vanilla JavaScript, Playwright already installed in `ui-web`.

## Global Constraints

- Create only `ui-web/prototypes/good-game-ui-lab.html` and `ui-web/build/good-game-ui-lab-verify.cjs`; do not modify B8 or live clients.
- Demonstration values are explicit and never enter runtime contracts.
- Amber marks decisions, cyan marks information, red marks threats/damage; no meaning relies on color alone.
- Keyboard controls: `1`/`2`, `A`, `X`, `W`, `Space`, `Escape`, `Tab`, `Enter`.
- Verify 1440×1000 and 375×900 with no document-level horizontal overflow.

---

### Task 1: Tactical scene and information hierarchy

**Files:**
- Create: `ui-web/prototypes/good-game-ui-lab.html`
- Test: `ui-web/build/good-game-ui-lab-verify.cjs`

**Interfaces:**
- Produces: `.contact[data-contact]`, `#inspect`, `#contact-name`, `#contact-data`, `[data-mode]`, `#event-log`.
- Consumes: none.

- [ ] **Step 1: Write the failing smoke test**

```js
await page.goto('http://localhost:3000/good-game-ui-lab.html', {waitUntil:'networkidle'});
assert.equal(await page.locator('.contact').count(), 3);
await page.click('[data-contact="meridian"]');
assert.match(await page.locator('#contact-name').textContent(), /Меридиан/);
assert.equal(await page.locator('#inspect').isVisible(), true);
```

- [ ] **Step 2: Run test and verify failure**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: HTTP 404 because the prototype does not exist.

- [ ] **Step 3: Implement the standalone scene**

Create a full viewport with a sparse SVG tactical map, three distinct ship silhouettes, one top status line, one bottom mode rail and a contextual right inspector. Include explicit `.contact`, `#inspect`, `#contact-name`, `#contact-data`, `[data-mode]` and `#event-log` hooks. Add responsive CSS that turns the inspector into a bottom sheet below 700 px and disables decorative animation under `prefers-reduced-motion`.

- [ ] **Step 4: Run the smoke test**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: contact selection and inspector assertions pass.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/good-game-ui-lab.html ui-web/build/good-game-ui-lab-verify.cjs
git commit -m "feat: add tactical UI laboratory scene"
```

### Task 2: Scanner, dialogue and combat transitions

**Files:**
- Modify: `ui-web/prototypes/good-game-ui-lab.html`
- Modify: `ui-web/build/good-game-ui-lab-verify.cjs`

**Interfaces:**
- Produces: `selectContact(id)`, `setMode(mode)`, `scanContact()`, `selectWeapon(id)`, `assignWeapons(id)`, `endTurn()`.
- State: `selectedContact`, `selectedWeapons: Set`, `assignments: Object`, `scanned: Set`, `hull: Object`.

- [ ] **Step 1: Add failing transition assertions**

```js
await page.click('[data-mode="scan"]');
await page.click('#scan-action');
assert.equal(await page.evaluate(() => scanned.has('meridian')), true);
await page.click('[data-mode="weapons"]');
await page.click('[data-weapon="pulse"]');
await page.click('[data-weapon="rail"]');
assert.deepEqual(await page.evaluate(() => [...selectedWeapons].sort()), ['pulse','rail']);
await page.click('[data-contact="warden"]');
assert.equal(await page.evaluate(() => selectedWeapons.size), 0);
assert.equal(await page.evaluate(() => assignments.pulse), 'warden');
```

- [ ] **Step 2: Run and verify missing behavior**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: FAIL because scanner and weapon functions are absent.

- [ ] **Step 3: Implement explicit transitions**

Implement scanner progress/result, a two-choice dialogue with focus restoration, independent weapon toggles, range explanations, per-target slot numbers, assignment cleanup, `A`/`X`/`W`/`1`/`2`/`Space`/`Escape`, and an event log entry for each completed action. Out-of-range weapons retain their previous assignment and do not mark the new target.

- [ ] **Step 4: Run interaction tests**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: all scanner, dialogue, range, assignment and turn assertions pass with no browser errors.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/good-game-ui-lab.html ui-web/build/good-game-ui-lab-verify.cjs
git commit -m "feat: demonstrate tactical UI decision loop"
```

### Task 3: Responsive, keyboard and visual verification

**Files:**
- Modify: `ui-web/prototypes/good-game-ui-lab.html`
- Modify: `ui-web/build/good-game-ui-lab-verify.cjs`

**Interfaces:**
- Consumes: all Task 2 selectors and state.
- Produces: `build/good-game-ui-lab-verification/desktop.png`, `mobile.png`, `result.json`.

- [ ] **Step 1: Add failing accessibility and layout assertions**

```js
await page.keyboard.press('Tab');
assert.notEqual(await page.evaluate(() => document.activeElement.tagName), 'BODY');
await page.setViewportSize({width:375,height:900});
const size = await page.evaluate(() => ({viewport:innerWidth,document:document.documentElement.scrollWidth}));
assert.equal(size.document,size.viewport);
```

- [ ] **Step 2: Run and diagnose failures**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: any focus, clipping or overflow assertion identifies its exact selector.

- [ ] **Step 3: Correct layout and focus styling**

Use visible `:focus-visible` outlines, a mobile bottom sheet, scrollable inspector content and flexible labels. Do not shrink body text to hide overflow. Keep touch actions available without hover.

- [ ] **Step 4: Run full verification and capture evidence**

Run: `cd ui-web && node build/good-game-ui-lab-verify.cjs`
Expected: `status: "ok"`, empty `errors`, desktop/mobile screenshots and no horizontal overflow.

- [ ] **Step 5: Review screenshots and final diff**

Read both PNG files, inspect hierarchy and states, then run:

```bash
git diff --check -- ui-web/prototypes/good-game-ui-lab.html ui-web/build/good-game-ui-lab-verify.cjs
```

Expected: no whitespace errors. Confirm B8 has no diff.

- [ ] **Step 6: Commit**

```bash
git add ui-web/prototypes/good-game-ui-lab.html ui-web/build/good-game-ui-lab-verify.cjs
git commit -m "test: verify tactical UI laboratory"
```
