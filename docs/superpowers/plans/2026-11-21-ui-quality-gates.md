# UI quality gates implementation plan

> Execute inline in the current session. No subagents. Preserve the existing B8 race selection, forged-panel local heating, and their regression tests.

**Goal:** Finish the technical issues found during the full project review without changing game behavior, then commit and push the verified result.

**Scope:** E2E typing and lint, Vitest runtime isolation, production chunking, Node/Gradle warnings, full regression, commit and push. Multiplayer implementation is out of scope.

---

### Task 1: Type the E2E browser contracts

**Files:**
- Create: `ui-web/e2e/b8-test-globals.d.ts`
- Modify: E2E files reported by ESLint, including `ui-web/e2e/b8-kovanye-forged.spec.ts` and `ui-web/e2e/multi-client-live.spec.ts`

1. Inventory every `any` reported by ESLint and the browser globals used by the E2E suites.
2. Add structural declarations for the B8 UI, renderer, animation, configuration, and test hooks. Use concrete properties where stable and `unknown`/records at open boundaries.
3. Replace `(window as any)` with typed `window` access, `page: any` with Playwright `Page`, and callback `any[]` with appropriate `unknown[]` or precise tuples.
4. Add a dedicated E2E TypeScript project/check if the existing `tsc -b` does not validate E2E.
5. Verify with `npm run lint` and the E2E TypeScript check. Expected: zero errors, no disabled lint rule.

### Task 2: Remove test-runner and production-build warnings

**Files:**
- Modify: `ui-web/vitest.config.ts`
- Modify: `ui-web/vite.config.ts`

1. Use the stable Vitest threads pool with shared workers; process only `?raw` CSS imports so source-contract tests retain their inputs without sending application styles through jsdom's css-tree matcher.
2. Split production dependencies into stable React, Radix, charting, and remaining vendor chunks via Rollup `manualChunks`.
3. Run `npm test -- --reporter=dot`; expect 321 passing tests and no csstree/JSDOM warning.
4. Run `npm run build`; expect a successful build with no chunk-size warning.

### Task 3: Fix process-launch and build warnings

**Files:**
- Modify: `ui-web/e2e/multi-client-live.spec.ts`
- Modify: relevant Gradle configuration only if diagnostics identify a local deprecation

1. Replace Windows `spawn(..., {shell: true})` with direct execution of the concrete Gradle command and argument array, preserving cleanup.
2. Diagnose Node color-environment and Gradle deprecation warnings with targeted runs; fix project-owned causes without hiding output.
3. Run the forged and multi-client E2E suites and `npm run test:server`.

### Task 4: Full verification and delivery

**Files:** all intended changes above plus the three pre-existing B8 changes.

1. Run all unit tests, lint, production build, server tests, full Playwright suite, and full Gradle `check`.
2. Run `git diff --check`, inspect status and the complete diff, and ensure no generated test artifacts are staged.
3. Verify branch and remote, commit the intended changes with a focused message, and push `main`.
4. Report actual test totals, commit SHA, and push result.
