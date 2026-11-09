# Player Profile B8 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a reusable B8 «Пилот» overlay backed by real player name and reputation data, with an editable standalone prototype.

**Architecture:** Extend render schema 1 with an optional `interaction.player` projection of existing `PlayerState`; do not alter saves. Map that projection into web state and render one shared `PlayerPanel` from `App` in both space and planet modes.

**Tech Stack:** Kotlin, Jackson, React 19, TypeScript, Vitest, Testing Library, Playwright, CSS.

## Global Constraints

- Keep render `schemaVersion = 1`; new field is optional.
- Do not change save v1, migrations, gameplay reducers, or reputation rules.
- Never replace missing live profile data with demo values.
- Preserve the standalone editable prototype in `ui-web/prototypes/player-profile-v1.html`.
- Merge committed branch heads only; do not discard work in other worktrees.

---

### Task 1: Render player projection

**Files:**
- Modify: `render-api/src/main/kotlin/org/oncraft/render/api/RenderContract.kt`
- Modify: `render-api/src/test/kotlin/org/oncraft/render/api/RenderJsonTest.kt`
- Modify: `render-bridge/src/main/kotlin/org/oncraft/render/bridge/InteractionBoundary.kt`
- Modify: `render-bridge/src/test/kotlin/org/oncraft/render/bridge/InteractionSnapshotProviderTest.kt`

**Interfaces:**
- Produces: `RenderPlayer(playerId: String, name: String, reputation: Map<String, Int>)` and optional `RenderInteraction.player`.

- [ ] **Step 1: Add failing JSON and provider tests**

Add a round-trip assertion using:

```kotlin
val player = RenderPlayer(
    playerId = "player-1",
    name = "Ranger",
    reputation = mapOf("rangers" to 25, "pirates" to -15),
)
val snapshot = demoSnapshot(interaction = RenderInteraction(credits = 500, player = player))
assertEquals(player, decode(encode(snapshot)).interaction?.player)
```

Use the file's existing encoder/decoder and snapshot fixture names rather than introducing a parallel fixture. Extend the existing provider test fixture with `name = "Ranger"` and reputation, then assert:

```kotlin
assertEquals("player-1", interaction.player?.playerId)
assertEquals("Ranger", interaction.player?.name)
assertEquals(mapOf("rangers" to 5), interaction.player?.reputation)
```

- [ ] **Step 2: Run focused tests and verify RED**

Run: `./gradlew :render-api:test :render-bridge:test`
Expected: compilation fails because `RenderPlayer` and `RenderInteraction.player` do not exist.

- [ ] **Step 3: Add the minimal projection**

In `RenderContract.kt` add:

```kotlin
data class RenderPlayer(
    val playerId: String,
    val name: String,
    val reputation: Map<String, Int> = emptyMap(),
)
```

Add `val player: RenderPlayer? = null` after `credits` in `RenderInteraction`. In `InteractionBoundary` populate it in `cached = RenderInteraction(...)`:

```kotlin
player = RenderPlayer(
    playerId = player.playerId,
    name = player.name,
    reputation = player.reputation,
),
```

- [ ] **Step 4: Run focused tests and verify GREEN**

Run: `./gradlew :render-api:test :render-bridge:test`
Expected: both tasks pass.

- [ ] **Step 5: Commit the vertical backend slice**

```bash
git add render-api render-bridge docs/superpowers/plans/2026-11-06-player-profile-b8.md
git commit -m "feat: expose player profile through render bridge"
```

### Task 2: Web player state and panel

**Files:**
- Modify: `ui-web/src/runtime/renderContract.ts`
- Modify: `ui-web/src/types.ts`
- Modify: `ui-web/src/data/demo.ts`
- Modify: `ui-web/src/runtime/snapshotMapper.ts`
- Modify: `ui-web/src/runtime/snapshotMapper.test.ts`
- Create: `ui-web/src/components/shared/PlayerPanel.tsx`
- Create: `ui-web/src/components/shared/PlayerPanel.test.tsx`
- Modify: `ui-web/src/styles/overlays.css`

**Interfaces:**
- Consumes: optional `RenderInteraction.player` from Task 1.
- Produces: `PlayerProfile` and `PlayerPanel({ state, dispatch })`.

- [ ] **Step 1: Add failing mapper and panel tests**

Mapper test snapshot interaction:

```ts
player: { playerId: 'player-1', name: 'Ranger', reputation: { rangers: 25, pirates: -15 } }
```

Assert the mapped `state.player` equals that object. Map a second snapshot without `player` and assert `state.player === null`.

Panel tests render:

```tsx
<PlayerPanel state={initialGameState} dispatch={dispatch} />
```

Assert «Рейнджер», «12 840», positive/negative reputation, and quick-link dispatch actions for `ship`, `inventory`, and `quests`. Render live state with `player: null` and assert «Профиль пилота не передан».

- [ ] **Step 2: Run tests and verify RED**

Run: `npm test -- src/runtime/snapshotMapper.test.ts src/components/shared/PlayerPanel.test.tsx`
Expected: TypeScript/test failure because profile mapping and panel are absent.

- [ ] **Step 3: Implement state mapping and panel**

Add these web contract types:

```ts
export interface RenderPlayer {
  playerId: string
  name: string
  reputation: Record<string, number>
}

export interface PlayerProfile {
  id: string
  name: string
  reputation: Record<string, number>
}
```

Add optional `player?: RenderPlayer | null` to render interaction and `player?: PlayerProfile | null` to `GameState`. Map live values explicitly:

```ts
player: snapshot.interaction?.player
  ? {
      id: snapshot.interaction.player.playerId,
      name: snapshot.interaction.player.name,
      reputation: snapshot.interaction.player.reputation,
    }
  : null,
```

Add a clearly demo-only profile to `initialGameState`. Implement `PlayerPanel` as a read-only summary with monogram, credits, ship, hull, location, turn, reputation bars, and three `SoundButton` navigation controls. Use numeric reputation values only; do not invent ranks or thresholds. Add responsive B8 CSS in a dedicated `.player-panel` section.

- [ ] **Step 4: Run tests and verify GREEN**

Run: `npm test -- src/runtime/snapshotMapper.test.ts src/components/shared/PlayerPanel.test.tsx`
Expected: all focused tests pass.

- [ ] **Step 5: Commit the panel slice**

```bash
git add ui-web/src ui-web/src/styles/overlays.css
git commit -m "feat: add live player profile panel"
```

### Task 3: Shared navigation and editable prototype

**Files:**
- Create: `ui-web/prototypes/player-profile-v1.html`
- Modify: `ui-web/src/App.tsx`
- Modify: `ui-web/src/App.b8.test.tsx`
- Modify: `ui-web/src/components/shared/UtilityBar.tsx`
- Modify: `ui-web/e2e/hud-b8-live.spec.ts`
- Modify: `ui-web/README.md`

**Interfaces:**
- Consumes: `PlayerPanel`, `OverlayId`, shared `Overlay` and `UtilityBar`.
- Produces: overlay ID `player`, button «Пилот», keyboard shortcut `P`.

- [ ] **Step 1: Add failing App and e2e coverage**

App test:

```tsx
await user.click(screen.getByRole('button', { name: /Пилот/ }))
expect(screen.getByRole('dialog', { name: 'Пилот' })).toBeInTheDocument()
await user.keyboard('{Escape}')
await user.keyboard('p')
expect(screen.getByRole('dialog', { name: 'Пилот' })).toBeInTheDocument()
```

Extend the existing shared-overlay e2e list with `{ button: 'Пилот', dialog: 'Пилот' }` so the same sequence runs before and after landing.

- [ ] **Step 2: Run focused tests and verify RED**

Run: `npm test -- src/App.b8.test.tsx`
Expected: «Пилот» button is not found.

- [ ] **Step 3: Build and inspect the standalone prototype**

Create a self-contained HTML/CSS document using the approved B8 palette, monogram, summary, reputation bars, and quick links. Keep content in semantic sections and CSS variables at the top so colors and spacing can be edited without changing layout markup. Open it in the preview browser and inspect desktop and narrow layouts; stop the temporary server afterward.

- [ ] **Step 4: Connect the real overlay**

Add `player` to `OverlayId`, import and mount `PlayerPanel` in `App` inside `<Overlay title="Пилот">`, and add `P` handling next to `J`/`M`. Add `{ id: 'player', label: 'Пилот', icon: UserRound, key: 'P' }` to `UtilityBar`. Document the shortcut and prototype path in `ui-web/README.md`.

- [ ] **Step 5: Run focused tests and verify GREEN**

Run: `npm test -- src/App.b8.test.tsx src/components/shared/PlayerPanel.test.tsx`
Run: `npx playwright test e2e/hud-b8-live.spec.ts -g "shared B8 overlays"`
Expected: unit and browser tests pass in space and on planet.

- [ ] **Step 6: Commit navigation and prototype**

```bash
git add ui-web/prototypes/player-profile-v1.html ui-web/src ui-web/e2e/hud-b8-live.spec.ts ui-web/README.md
git commit -m "feat: connect shared player HUD and prototype"
```

### Task 4: Branch consolidation and full verification

**Files:**
- Verify only: all modified files and branch ancestry.

- [ ] **Step 1: Verify branch topology**

Run: `git fetch --all --prune`
Run: `git branch --no-merged main`
Expected before merging remote main: `origin/main` only if new remote commits exist; all local feature branches are already ancestors.

- [ ] **Step 2: Merge every remaining branch**

Merge each branch reported by `git branch --no-merged main`, including `origin/main`, with `git merge --no-ff <branch>`. Do not reset or force-push. If a conflict occurs, preserve both the completed player UI and incoming Earth renderer changes, then rerun affected tests.

- [ ] **Step 3: Run full checks**

From `ui-web` run:

```bash
npm test && npm run test:e2e && npm run lint && npm run build
```

From repository root run:

```bash
./gradlew :render-api:check :render-bridge:check
```

Run `git diff --check` and `git status --short`. Record actual test totals; do not copy prior totals.

- [ ] **Step 4: Inspect visual evidence and final state**

Capture «Пилот» at 1024 × 768 and 1440 × 900, inspect both images, verify no clipping or overlap, and confirm no test server remains on ports `4173` or `7100`. Report merged branches, commit IDs, checks, and any live-render verification not performed.
