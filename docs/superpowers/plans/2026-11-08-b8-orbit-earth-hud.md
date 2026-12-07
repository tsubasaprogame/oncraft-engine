# B8 Orbit and Earth HUD Navigation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Вернуть в игровой HUD B8 рабочую кнопку перехода между планетой и орбитой.

**Architecture:** Используется существующая `#context-action`, которая через `syncSpaceUi()` уже вызывает `enterSpace()` и `landOnEarth()`. CSS возвращает кнопку перед `#turn-action`; новых состояний и обработчиков нет.

**Tech Stack:** HTML, CSS, существующий JavaScript B8, Playwright.

## Global Constraints

- Меняются только `ui-web/prototypes/city-command-center-v8.html` и `ui-web/e2e/b8-space-hud-declutter.spec.ts`.
- Подписи: «На орбиту ↑» на планете, «К Земле ↓» в космосе.
- `#turn-action` остаётся крайней справа; `.space-mode` и `.space-hint` остаются скрытыми.
- Live React HUD, CoreLib, API и сохранения не затрагиваются.
- Команды запускаются из `ui-web`, коммиты выполняются из корня репозитория.

---

### Task 1: Видимый переход орбита—Земля

**Files:**
- Modify: `ui-web/e2e/b8-space-hud-declutter.spec.ts`
- Modify: `ui-web/prototypes/city-command-center-v8.html:154`

**Interfaces:**
- Consumes: `#context-action`, `#turn-action`, `enterSpace()`, `landOnEarth()`, `#space-scene`, `#city-scene`.
- Produces: видимая кнопка с реальными переходами в обоих режимах B8.

- [ ] **Step 1: Написать падающие проверки**

В существующем цикле проверки размеров заменить ожидание скрытой кнопки:

```ts
await expect(page.locator('#context-action')).toBeHidden()
```

на проверку видимости и подписи:

```ts
await expect(page.locator('#context-action')).toBeVisible()
await expect(page.locator('#context-action')).toHaveText(scene === 'space' ? 'К Земле ↓' : 'На орбиту ↑')
```

Добавить отдельный тест реальных кликов:

```ts
test('context action moves between orbit and Earth from the game HUD', async ({ page }) => {
  await page.goto(prototype)
  const contextAction = page.locator('#context-action')
  await expect(contextAction).toBeVisible()
  await expect(contextAction).toHaveText('На орбиту ↑')
  await contextAction.click()
  await expect(page.locator('#space-scene')).toBeVisible()
  await expect(page.locator('#city-scene')).toBeHidden()
  await expect(contextAction).toHaveText('К Земле ↓')
  await contextAction.click()
  await expect(page.locator('#city-scene')).toBeVisible()
  await expect(page.locator('#space-scene')).toBeHidden()
  await expect(contextAction).toHaveText('На орбиту ↑')
})
```

- [ ] **Step 2: Подтвердить RED**

Run: `npx playwright test e2e/b8-space-hud-declutter.spec.ts`
Expected: FAIL, потому что `#context-action` скрыта текущим CSS и не может быть нажата.

- [ ] **Step 3: Вернуть существующую кнопку минимальной CSS-правкой**

Заменить:

```css
#context-action,.space-mode,.space-hint{display:none!important}
```

на:

```css
#context-action{display:block!important;order:-1}.space-mode,.space-hint{display:none!important}
```

- [ ] **Step 4: Подтвердить GREEN**

Run: `npx playwright test e2e/b8-space-hud-declutter.spec.ts`
Expected: все проверки файла PASS на 1440, 1024, 800 и 390 px, включая два реальных перехода.

- [ ] **Step 5: Запустить регрессию**

Run: `node --test prototypes/tests/*.test.cjs && npm run test:e2e`
Expected: все unit-тесты PASS; браузерный набор PASS. Если многоклиентский live-тест превысит стартовый timeout, отдельно выполнить `npx playwright test e2e/multi-client-live.spec.ts` и сообщить оба фактических результата.

- [ ] **Step 6: Проверить и закоммитить**

```bash
git diff --check
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-space-hud-declutter.spec.ts
git commit -m "Restore B8 orbit and Earth HUD navigation"
git status --short
```
