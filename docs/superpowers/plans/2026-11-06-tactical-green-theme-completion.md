# Tactical Green Theme Completion Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the remaining blue/teal fixed colors from the shared HUD and ship blueprint while preserving the approved B8 green theme, the minimal theme, and interface document v1.

**Architecture:** Extend the existing semantic token sets rather than adding a theme. Shared chrome reads CSS variables; the animated canvas resolves its inherited variables during drawing. Source tests prevent fixed-color regressions and Playwright verifies real computed styles and layouts.

**Tech Stack:** React 19, TypeScript, CSS custom properties, Canvas 2D, Vitest, Testing Library, Playwright.

## Global Constraints

- Keep `ThemeId = 'tactical' | 'minimal'` and `INTERFACE_VERSION = 1` unchanged.
- Preserve tactical accent `#b7f36b`, page `#0d100c`, scene `#0b0e0a`, and minimal accent `#175fcc`.
- Do not change gameplay state, render messages, saves, or panel behavior. Keep approved layout geometry except for the separately tested planet-port correction documented below.
- Do not rewrite the approved `ui-web/prototypes/city-command-center-v8.html` green mockup.
- Run focused tests before the full web regression; leave no development server running.

---

### Task 1: Semantic green chrome and ship blueprint

**Files:**
- Modify: `ui-web/src/ui/themes.test.tsx`
- Modify: `ui-web/src/themes/tactical.css`
- Modify: `ui-web/src/themes/minimal.css`
- Modify: `ui-web/src/App.css`
- Modify: `ui-web/src/components/planet/ShipBlueprint.tsx`
- Modify: `ui-web/src/ui/LayoutEditor.tsx`

**Interfaces:**
- Consumes: existing `[data-theme='tactical'|'minimal']` inheritance and `ShipBlueprint({ shipName }: { shipName: string })`.
- Produces: CSS tokens `--shadow-utility`, `--shadow-radial`, `--radial-halo`, `--blueprint-fill-core`, `--blueprint-fill-face`, `--blueprint-stroke-core`, `--blueprint-stroke-face`; no new TypeScript public API.

- [ ] **Step 1: Write the failing source tests**

Add `ShipBlueprint.tsx?raw` to `themes.test.tsx`, include `appSource` and the blueprint source in the fixed-color prohibition, and require every new token in both themes:

```ts
import shipBlueprintSource from '../components/planet/ShipBlueprint.tsx?raw'

const additionalTokens = [
  'shadow-utility', 'shadow-radial', 'radial-halo',
  'blueprint-fill-core', 'blueprint-fill-face',
  'blueprint-stroke-core', 'blueprint-stroke-face',
]
for (const token of additionalTokens) {
  expect(tacticalSource).toContain(`--${token}:`)
  expect(minimalSource).toContain(`--${token}:`)
}
for (const source of [spaceSource, planetSource, overlaysSource, editorSource, appSource, shipBlueprintSource]) {
  expect(source).not.toMatch(/#[\da-f]{3,8}\b|rgba?\(|oklch\(|var\(--(?:navy|cyan|amber|red|green)-|var\(--text-(?:100|300|500)\b|:\s*(?:white|black)\b/i)
}
```

- [ ] **Step 2: Run the tests and confirm RED**

Run: `cd ui-web && npm test -- src/ui/themes.test.tsx`
Expected: FAIL on missing tokens and existing fixed colors in `App.css` and `ShipBlueprint.tsx`.

- [ ] **Step 3: Add the semantic token values**

In tactical use green values; in minimal use the established blue/neutral equivalents:

```css
--shadow-utility: 0 8px 28px rgb(0 0 0 / 24%);
--shadow-radial: 0 24px 80px rgb(0 0 0 / 45%);
--radial-halo: rgb(183 243 107 / 5%);
--blueprint-fill-core: rgb(183 243 107 / 18%);
--blueprint-fill-face: rgb(85 120 66 / 55%);
--blueprint-stroke-core: #d5ffa0;
--blueprint-stroke-face: #8ba977;
```

For minimal, use `rgb(23 95 204 / 5%)` for the halo, `rgb(23 95 204 / 16%)` for the core fill, `rgb(69 85 104 / 18%)` for face fill, `#175fcc` for core stroke, and `#7ca3d6` for face stroke. Use its existing softer shadow alphas.

Replace fixed colors in `App.css` with `var(--border-default)`, `var(--surface-glass-strong)`, `var(--text-secondary)`, `var(--accent-notice)`, `var(--accent-success)`, `var(--accent-danger)`, `var(--surface-backdrop)`, `var(--shadow-utility)`, `var(--radial-halo)`, and `var(--shadow-radial)` according to each property's role.

- [ ] **Step 4: Resolve blueprint colors from CSS**

Inside `draw()`, read the inherited values and use them for the six faces:

```ts
const styles = getComputedStyle(canvas)
// inside faces.forEach:
const core = index === 5
context.fillStyle = styles.getPropertyValue(core ? '--blueprint-fill-core' : '--blueprint-fill-face').trim()
context.strokeStyle = styles.getPropertyValue(core ? '--blueprint-stroke-core' : '--blueprint-stroke-face').trim()
```

Keep the existing geometry, animation, cleanup, and `ShipBlueprint` props unchanged. Change only the visible option copy in `LayoutEditor.tsx` to `Тактическая · зелёная`.

- [ ] **Step 5: Run focused tests and confirm GREEN**

Run: `cd ui-web && npm test -- src/ui/themes.test.tsx src/components/planet/ShipLoadout.test.tsx`
Expected: all focused tests PASS.

- [ ] **Step 6: Commit the semantic theme implementation**

```bash
git add ui-web/src/ui/themes.test.tsx ui-web/src/themes/tactical.css ui-web/src/themes/minimal.css ui-web/src/App.css ui-web/src/components/planet/ShipBlueprint.tsx ui-web/src/ui/LayoutEditor.tsx
git commit -m "feat: complete tactical green theme tokens"
```

---

### Task 2: Browser acceptance and editable documentation

**Files:**
- Modify: `ui-web/e2e/hud-b8-live.spec.ts`
- Modify: `ui-web/README.md`

**Interfaces:**
- Consumes: semantic tokens and existing B8 controls `Пилот P`, `Корабль`, `Маршрут`, `Сесть`, `Открыть меню игры`, and `Настроить интерфейс`.
- Produces: deterministic screenshots `green-space-{width}.png`, `green-ship-{width}.png`, `green-menu-{width}.png`, and `green-planet-{width}.png`; no runtime API changes.

- [ ] **Step 1: Add the failing browser acceptance**

Add a test that loads both 1024×768 and 1440×900, verifies tactical and its computed accent/blueprint tokens, captures space and ship, opens the radial menu through its launcher, lands through the real reducer route, captures the planet, and checks document/dialog bounds. After the loop, select `minimal` and then `tactical` in the layout editor and assert the computed accent changes from `rgb(23, 95, 204)` to `rgb(183, 243, 107)` without a theme identifier change elsewhere:

```ts
await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', 'tactical')
await expect(page.getByTestId('game-shell')).toHaveCSS('--accent-primary', '#b7f36b')
await expect(page.locator('.ship-blueprint canvas')).toHaveCSS('--blueprint-stroke-core', '#d5ffa0')
await expectDocumentFits(page)
```

Use the existing `expectInViewport`, `expectDocumentFits`, button names, and two end-turn route flow already present in this file; do not add arbitrary timeouts.

- [ ] **Step 2: Run the new browser test**

Run: `cd ui-web && npx playwright test e2e/hud-b8-live.spec.ts -g "green tactical theme"`
Expected: FAIL before Task 1 on the old blueprint token, PASS after Task 1. Inspect every generated screenshot for clipping and old blue/teal chrome.

- [ ] **Step 3: Document the completed theme contract**

Add to the UI setup section of `ui-web/README.md`:

```md
Основная тема `tactical` — согласованная зелёная B8. Её поверхности, состояния соединения, меню и Canvas-проекция корабля используют общие семантические токены. В редакторе она отображается как «Тактическая · зелёная»; переключение на `minimal` меняет только оформление и не сбрасывает раскладку.
```

- [ ] **Step 4: Run the complete web regression**

Run: `cd ui-web && npm test && npm run test:server && npm run test:e2e && npm run lint && npm run build && git diff --check`
Expected: zero failed tests, lint errors, build errors, or whitespace errors; record actual test counts.

- [ ] **Step 5: Commit, verify branches, and push**

```bash
git add ui-web/e2e/hud-b8-live.spec.ts ui-web/README.md docs/superpowers/plans/2026-11-06-tactical-green-theme-completion.md
git commit -m "test: verify tactical green theme across HUD"
git fetch --all --prune
git branch -a --no-merged main
# Merge any newly reported branch before pushing; do not force-push.
git push origin main
```

Expected: all branches merged, `origin/main` updated without force, and no tracked working-tree changes. Leave only pre-existing untracked `.superpowers/` artifacts untouched.

---

## Addendum: planet-port correction found during visual acceptance

The first planet screenshots exposed a pre-existing default-layout defect: `planet-screen` occupied only 3 of 16 rows, while its registered commands had no visual classes and were positioned inside that compressed area. This was independent of the color-token change.

The correction is limited to `ui-web/src/ui/schema.ts`, `ui-web/src/ui/CommandButton.tsx`, `ui-web/src/components/PlanetScreen.tsx`, and `ui-web/src/styles/planet.css`. The port panel now fills the 15 rows below resources; facility commands form a vertical left rail, mode and dialogue commands use the top bar, and contextual actions use the lower panels. Shared command classes read the existing theme tokens.

The browser acceptance verifies scene height, viewport bounds, text/button overflow, and non-overlap with headings, descriptions, and the persistent route notice at both desktop sizes. This correction is committed separately from the semantic theme tokens.
