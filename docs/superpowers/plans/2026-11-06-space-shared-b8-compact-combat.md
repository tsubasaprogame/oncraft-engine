# Compact B8 Space Combat Dock Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the large central weapon card with a compact two-row B8 dock while proving that the same shared overlays work in space and on a planet.

**Architecture:** Keep all behavior and shared overlay ownership unchanged. Adjust only the default layout contract, minimum control sizes, weapon-slot presentation, B8 CSS, and acceptance tests.

**Tech Stack:** React 19, TypeScript, Vitest, Testing Library, Playwright, CSS.

## Global Constraints

- Do not change gameplay reducers, commands, `FlightSession`, render contract, or save v1.
- Do not duplicate shared B8 overlays by screen.
- Preserve all five weapon slots, four assignment commands, active range circle, and accessible labels.
- Do not create commits unless the owner separately requests them.

---

### Task 1: Compact layout contract

**Files:**
- Modify: `ui-web/src/ui/schema.test.ts`
- Modify: `ui-web/src/ui/schema.ts`
- Modify: `ui-web/src/ui/panels.tsx`
- Modify: `ui-web/src/ui/commands.tsx`

**Interfaces:**
- Consumes: `createDefaultInterfaceDocument(): InterfaceDocumentV1`, `validateInterfaceDocument(...)`.
- Produces: default `space-weapons` geometry `{ x: 4, y: 14, width: 16, height: 2 }`; `space.hud.minHeight = 2`; `space.weapons.minHeight = 2`; `space.weaponSlot.minHeight = 1`.

- [ ] **Step 1: Write the failing layout test**

Replace `fits the default weapon panel tightly around its controls` with assertions that check the complete dock geometry:

```ts
it('places weapons in a compact two-row dock below the main ship HUD', () => {
  const items = createDefaultInterfaceDocument().screens.space.items
  const weapons = items.find((item) => item.id === 'space-weapons')!
  const hud = items.find((item) => item.id === 'space-hud')!
  const context = items.find((item) => item.id === 'space-context-actions')!
  const slots = items.filter((item) => item.definitionId === 'space.weaponSlot')
  const commands = items.filter((item) => item.parentId === 'space-weapons' && item.kind === 'command' && item.definitionId !== 'space.weaponSlot')

  expect(weapons).toMatchObject({ x: 4, y: 14, width: 16, height: 2 })
  expect(hud).toMatchObject({ x: 0, y: 12, width: 24, height: 2 })
  expect(context).toMatchObject({ x: 4, y: 10, width: 16, height: 2 })
  expect(slots.map((item) => [item.y, item.height])).toEqual(Array(5).fill([14, 1]))
  expect(commands.map((item) => [item.y, item.height])).toEqual(Array(4).fill([15, 1]))
  expect(validateInterfaceDocument(createDefaultInterfaceDocument(), registryIds).success).toBe(true)
})
```

- [ ] **Step 2: Run the test and verify RED**

Run: `npm test -- src/ui/schema.test.ts`
Expected: FAIL because the current dock is at `y=5`, has height `3`, and slots have height `2`.

- [ ] **Step 3: Apply the minimal layout changes**

In `schema.ts`, use these exact items:

```ts
panelItem('space-weapons', 'space.weapons', 4, 14, 16, 2),
panelItem('space-hud', 'space.hud', 0, 12, 24, 2),
panelItem('space-context-actions', 'space.context', 4, 10, 16, 2),
panelItem('space-context-weapon', 'space.contextWeapon', 20, 10, 4, 2),
...boundCommands('space-weapon-slot', 'space.weaponSlot', 'slot', [0, 1, 2, 3, 4], 'space-weapons', 4, 14, 3, 1, 5),
commandItem('space-weapons-assign-all', 'space.weaponAssignAll', 'space-weapons', 4, 15, 4, 1),
commandItem('space-weapons-assign-unassigned', 'space.weaponAssignUnassigned', 'space-weapons', 8, 15, 4, 1),
commandItem('space-weapons-clear', 'space.weaponClear', 'space-weapons', 12, 15, 3, 1),
commandItem('space-weapons-clear-all', 'space.weaponClearAll', 'space-weapons', 15, 15, 3, 1),
```

Keep the main HUD commands in `y=13` and the context commands in their existing `y=10`/`y=11` rows. Set the HUD and weapon panel minima to height `2`; set the weapon-slot minimum to `2 × 1`, assignment-command minimum width to `3`, and clear-command minimum width to `2`.

- [ ] **Step 4: Run the test and verify GREEN**

Run: `npm test -- src/ui/schema.test.ts`
Expected: all schema tests PASS, including collision and command validation.

### Task 2: Compact weapon-slot presentation and browser acceptance

**Files:**
- Modify: `ui-web/src/ui/CommandButton.tsx`
- Modify: `ui-web/src/styles/space-b8.css`
- Modify: `ui-web/e2e/hud.spec.ts`

**Interfaces:**
- Consumes: current `WeaponState`, `labelFor(...)` accessible weapon description, layout item IDs.
- Produces: visible compact slot content plus `.weapon-slot-tooltip[role="tooltip"]`; no new command or state API.

- [ ] **Step 1: Write failing browser tests**

Add a test that opens weapons, checks the panel height is at most `110px`, checks five slots and four commands are reachable, checks the player ship is outside the dock rectangle, and captures 1024 × 768 and 1440 × 900 screenshots. Add hover/focus assertions:

```ts
const laser = itemCommand(page, 'space-weapon-slot-0')
await laser.hover()
await expect(laser.getByRole('tooltip')).toBeVisible()
await expect(laser.getByRole('tooltip')).toContainText('Урон')
await page.mouse.move(0, 0)
await laser.focus()
await expect(laser.getByRole('tooltip')).toBeVisible()
```

- [ ] **Step 2: Run the browser test and verify RED**

Run: `npx playwright test e2e/hud.spec.ts -g "compact combat dock"`
Expected: FAIL on panel height and missing tooltip.

- [ ] **Step 3: Implement the compact presentation**

In `CommandButton.tsx`, remove the two visible stat `<small>` elements and render them inside a tooltip after the target/out-of-range content:

```tsx
<span id={`${item.id}-tooltip`} role="tooltip" className="weapon-slot-tooltip">
  <strong>{weapon.name}</strong>
  <span>Урон {weapon.damage} · Дальность {weapon.range} км</span>
  <span>Инициатива {weapon.initiative} · {weapon.damageType === 'energy' ? 'Энергетический' : 'Взрывной'}</span>
  <span>Цель: {weaponTargetDestroyed ? 'уничтожена' : weaponTarget?.name ?? 'не назначена'}</span>
</span>
```

Include `${item.id}-tooltip` in `describedBy`. In `space-b8.css`, make the dock border subtle, remove the heavy central shadow, use compact slot typography, and position the tooltip above its slot. Show it only for `:hover`, `:focus-visible`, and `:focus-within`; hide decorative stats from the normal slot flow.

- [ ] **Step 4: Run the browser test and verify GREEN**

Run: `npx playwright test e2e/hud.spec.ts -g "compact combat dock"`
Expected: PASS at both desktop sizes; screenshots show a free central scene and a narrow lower dock.

### Task 3: Shared overlays on both screens and full regression

**Files:**
- Modify: `ui-web/e2e/hud-b8-live.spec.ts`
- Verify only: `ui-web/src/App.tsx`, `ui-web/src/components/shared/UtilityBar.tsx`

**Interfaces:**
- Consumes: existing shared overlay names and the existing `landOnEarth` interaction sequence.
- Produces: acceptance evidence for identical shared windows after planet landing; no component API changes.

- [ ] **Step 1: Add a failing shared-overlay acceptance test**

Start in space, open and close each of «Новости», «Поиск», «Корабль», «Инвентарь», «Журнал», and «Галактическая карта». Land on Earth using the existing route/end-turn/land sequence and repeat the same assertions. The expected dialog names are respectively `Новости`, `Поиск`, `Корабль и комплектация`, `Инвентарь`, `Журнал заданий`, and `Галактическая карта`.

- [ ] **Step 2: Run the new acceptance test**

Run: `npx playwright test e2e/hud-b8-live.spec.ts -g "shared B8 overlays work in space and on planet"`
Expected: PASS without production changes because `App.tsx` already owns these overlays outside the `space/planet` branch. If it fails, fix overlay ownership rather than adding planet-specific copies.

- [ ] **Step 3: Run all required checks**

Run from `ui-web`:

```bash
npm test
npm run test:e2e
npm run lint
npm run build
git diff --check
```

Expected: every command exits `0`; record actual test totals rather than copying previous results.

- [ ] **Step 4: Inspect visual evidence and workspace state**

Read the new space/planet screenshots, check for overlap and clipping, confirm the temporary Playwright server is no longer listening on port `4173`, and inspect `git status --short` without reverting unrelated work.
