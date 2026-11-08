# B8 Space HUD Decluttering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Перестроить только космический HUD B8 так, чтобы все кнопки нижней полосы были слева, а нужная информация — справа, без изменения игрового поведения и городской сцены.

**Architecture:** Изменения ограничены CSS-слоем существующего космического режима `.frame.space-active`; DOM, обработчики и состояние остаются прежними. Новый Playwright-тест фиксирует геометрию, адаптивность и неизменность городской нижней полосы.

**Tech Stack:** Автономный HTML/CSS, TypeScript, Playwright, Node.js unit tests.

## Global Constraints

- Единственный визуальный эталон: `ui-web/prototypes/city-command-center-v8.html`; новых макетов не создавать.
- Не изменять живой `ui-web/src`, игровые правила, CoreLib, стенд, Render API, формат сохранений и Interface Document.
- Сохранить все кнопки, горячие клавиши, выбор цели, автопилот, сканер, переговоры, оружие, завершение хода и посадку.
- Не добавлять новые панели, рамки, зависимости или форматы данных.
- Городская нижняя полоса и режим редактора не изменяются.

---

### Task 1: Космический HUD с управлением слева и информацией справа

**Files:**
- Create: `ui-web/e2e/b8-space-hud-declutter.spec.ts`
- Modify: `ui-web/prototypes/city-command-center-v8.html:123-133`
- Reference: `docs/superpowers/specs/2026-11-08-b8-space-hud-declutter-design.md`

**Interfaces:**
- Consumes: существующие `.frame.space-active`, `.city-bottom`, `.location-status`, `.utilities`, `.flight-actions`, `.space-vitals`, `.space-mode`, `.space-hint`, `.space-hover-card`, `.space-bearing` и переход через `#context-action`.
- Produces: CSS-геометрия космического HUD и Playwright-проверка `space controls stay left while essential information stays right`; JavaScript-интерфейсы не меняются.

- [ ] **Step 1: Write the failing geometry test**

Создать `ui-web/e2e/b8-space-hud-declutter.spec.ts` полностью:

```ts
import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enterSpace(page: Page) {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  await expect(page.locator('#space-scene')).toBeVisible()
}

async function visibleBox(page: Page, selector: string) {
  const locator = page.locator(selector)
  await expect(locator).toBeVisible()
  return (await locator.boundingBox())!
}

test('space controls stay left while essential information stays right', async ({ page }) => {
  for (const viewport of [
    { width: 1440, height: 900 },
    { width: 1024, height: 768 },
    { width: 800, height: 700 },
    { width: 390, height: 844 },
  ]) {
    await page.setViewportSize(viewport)
    await enterSpace(page)

    await expect(page.locator('.space-bearing')).toBeHidden()
    const bottom = page.locator('.city-bottom')
    await expect(bottom).toHaveCSS('display', 'flex')

    const frame = await visibleBox(page, '.frame')
    const menu = await visibleBox(page, '.location-status')
    const navigation = await visibleBox(page, '.city-bottom .utilities')
    const actions = await visibleBox(page, '.flight-actions')
    expect(menu.x).toBeGreaterThanOrEqual(frame.x)
    expect(navigation.x).toBeGreaterThanOrEqual(menu.x + menu.width)
    expect(actions.x).toBeGreaterThanOrEqual(navigation.x + navigation.width)

    const vitals = await visibleBox(page, '.space-vitals')
    expect(vitals.x).toBeGreaterThanOrEqual(frame.x)
    expect(vitals.x + vitals.width).toBeLessThanOrEqual(frame.x + frame.width)

    if (viewport.width > 650) {
      expect(vitals.x).toBeGreaterThan(frame.x + frame.width / 2)
      const mode = await visibleBox(page, '.space-mode')
      expect(mode.x).toBeGreaterThan(frame.x + frame.width / 2)
      if (viewport.width > 900) {
        const hint = await visibleBox(page, '.space-hint')
        expect(mode.y + mode.height).toBeLessThanOrEqual(hint.y + 1)
      } else {
        await expect(page.locator('.space-hint')).toBeHidden()
      }
    } else {
      await expect(page.locator('.space-mode')).toBeHidden()
      await expect(page.locator('.space-hint')).toBeHidden()
    }

    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)

    await page.locator('[data-space-target="meridian"]').focus()
    const target = await visibleBox(page, '#space-hover-card')
    expect(target.x).toBeGreaterThanOrEqual(frame.x)
    expect(target.x + target.width).toBeLessThanOrEqual(frame.x + frame.width)
    if (viewport.width > 650) {
      expect(target.x).toBeGreaterThan(frame.x + frame.width / 2)
      expect(target.y).toBeGreaterThanOrEqual(vitals.y + vitals.height - 1)
    }

    if (viewport.width === 1440) {
      await page.locator('[data-utility="weapons"]').click()
      await expect(page.locator('#weapon-tray')).toHaveClass(/open/)
      await page.locator('[data-space-target="meridian"]').hover()
      await page.screenshot({ path: 'test-results/visual/b8-space-declutter-desktop.png', fullPage: true, animations: 'disabled' })
      await page.locator('[data-utility="weapons"]').click()
    }
    if (viewport.width === 390) {
      await page.screenshot({ path: 'test-results/visual/b8-space-declutter-mobile.png', fullPage: true, animations: 'disabled' })
    }

    await page.locator('#context-action').scrollIntoViewIfNeeded()
    await page.locator('#context-action').click()
    await expect(page.locator('#city-scene')).toBeVisible()
    await expect(bottom).toHaveCSS('display', 'grid')
  }
})
```

- [ ] **Step 2: Run the test and verify the old layout fails**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-space-hud-declutter.spec.ts
```

Expected: FAIL on the visible `.space-bearing` and/or `.city-bottom` having `display: grid`; the new right-side geometry is not yet implemented.

- [ ] **Step 3: Add the minimal space-only CSS**

В `ui-web/prototypes/city-command-center-v8.html` вставить следующий блок непосредственно перед строкой `@media(prefers-reduced-motion:reduce){.space-scene...}` в космическом `<style>`. Он намеренно идёт после прежних адаптивных правил и переопределяет только геометрию космоса:

```css
/* B8 · чистый космический HUD: управление слева, данные справа. */
.space-vitals{right:22px;left:auto}
.space-hover-card{top:108px}
.space-mode{right:22px;bottom:70px;left:auto;text-align:right}
.space-bearing{display:none}
.frame.space-active .city-bottom{display:flex;align-items:center;gap:14px;overflow-x:auto;scrollbar-width:none}
.frame.space-active .city-bottom::-webkit-scrollbar{display:none}
.frame.space-active .city-bottom .location-status,
.frame.space-active .city-bottom .utilities,
.frame.space-active .city-bottom .flight-actions{flex:0 0 auto;justify-self:auto}
.frame.space-active .city-bottom .utilities{min-width:max-content;overflow:visible;padding:0}
.frame.space-active .city-bottom .flight-actions{margin:0}
@media(max-width:900px){.space-vitals{right:15px}.space-hover-card{top:108px}.space-mode{right:15px;left:auto}}
@media(max-width:650px){.space-vitals{right:12px}.space-hover-card{top:auto}.frame.space-active .city-bottom{gap:8px}}
```

Не менять разметку кнопок, их `onclick`, `syncSpaceUi()`, обработчики клавиш или состав информационных блоков.

- [ ] **Step 4: Run the new test and related behavior checks**

Run from `ui-web`:

```bash
npx playwright test e2e/b8-space-hud-declutter.spec.ts e2e/b8-space-catalog.spec.ts e2e/b8-space-theme.spec.ts e2e/hud-b8.spec.ts
```

Expected: all selected tests PASS; посадка возвращает городскую полосу к `display: grid`, а существующие курс, сканер, оружие, завершение хода и посадка продолжают работать.

- [ ] **Step 5: Inspect the generated visual evidence**

Проверить размеры файлов перед чтением:

```bash
stat -c '%n %s bytes' test-results/visual/b8-space-declutter-desktop.png test-results/visual/b8-space-declutter-mobile.png
```

Открыть оба изображения. Подтвердить: кнопки образуют одну левую группу; состояние корабля и цель находятся справа; центральной надписи нет; оружие и карточка цели не перекрыты; на ширине 390 px нет горизонтального переполнения документа. Если обнаружен дефект, изменить только CSS из Step 3 и повторить Step 4.

- [ ] **Step 6: Run the complete regression**

Run from `ui-web`:

```bash
node --test prototypes/tests/*.test.cjs && npm run test:e2e
```

Expected: 17 unit tests and 124 E2E tests PASS. Затем из корня репозитория:

```bash
git diff --check && git status --short
```

Expected: no whitespace errors; modified only the B8 HTML and the new Playwright spec, plus the previously committed design/plan documents if not yet committed.

- [ ] **Step 7: Commit the verified implementation**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-space-hud-declutter.spec.ts
git commit -m "Declutter B8 space HUD"
```

После коммита выполнить `git status --short`; рабочее дерево должно быть чистым. Не выполнять merge или push.
