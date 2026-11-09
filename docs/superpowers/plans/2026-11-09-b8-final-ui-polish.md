# B8 Final UI Polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Исправить материал пустых участков нижнего HUD, смысловые акценты ответов и доступность всех настроек без изменения одобренной компоновки B8.

**Architecture:** Все правки выполняются только в каноническом автономном B8 и существующих Playwright-спеках. HUD использует текущие `--hud-*` tokens, действия получают необязательный `primary: true`, а настройки сохраняют flex/grid-компоновку с прокруткой только активной секции.

**Tech Stack:** HTML, CSS, vanilla JavaScript, TypeScript Playwright, Vite, Node/Vitest.

## Global Constraints

- Единственный визуальный источник: `ui-web/prototypes/city-command-center-v8.html`; новых макетов не создавать.
- Не менять DOM нижнего HUD, размеры кнопок 34 × 34 px, шаг 40 px, порядок controls, игровые действия, Save Format v1, corelib и render contract.
- Не использовать позицию, id или текст ответа как CSS-условие акцента.
- Не добавлять расовые локальные цвета: использовать существующие `--hud-*` и `var(--accent)` tokens.
- Декоративные слои не перехватывают pointer events; editor layout и drag/drop сохраняются.
- Сначала failing test, затем минимальная реализация и passing test; каждая задача коммитится отдельно.
- Выполнение происходит inline в текущей сессии, без subagents.

## File Structure

- Modify `ui-web/prototypes/city-command-center-v8.html` — существующие CSS-правила, семантический признак двух действий и renderer ответов.
- Modify `ui-web/e2e/b8-ui-settings.spec.ts` — реальная прокрутка активной секции на desktop/mobile.
- Modify `ui-web/e2e/b8-layered-social-scenes.spec.ts` — нейтральные и главные ответы в баре/правительстве, независимость от порядка.
- Modify `ui-web/e2e/b8-material-hud.spec.ts` — материальная подложка всей нижней консоли и смена frame preset.

---

### Task 1: Прокрутка активной секции настроек

**Files:**
- Modify: `ui-web/e2e/b8-ui-settings.spec.ts`
- Modify: `ui-web/prototypes/city-command-center-v8.html:77`

**Interfaces:**
- Consumes: существующие `openBuilding('settings')`, `.settings-layout`, `.settings-section`, `[data-setting="reduced-motion"]`.
- Produces: `.settings-layout > div` с ограниченной высотой и `.settings-section { height: 100%; overflow-y: auto }`; JS API не меняется.

- [ ] **Step 1: Добавить failing desktop/mobile test**

Добавить в `ui-web/e2e/b8-ui-settings.spec.ts`:

```ts
test('general settings scroll to the last option on desktop and mobile', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await page.evaluate(() => (window as any).openBuilding('settings'))
    const section = page.locator('#settings-general')
    await expect(section).toBeVisible()
    expect(await section.evaluate(element => element.scrollHeight > element.clientHeight)).toBe(true)
    await section.hover()
    await page.mouse.wheel(0, 700)
    await expect.poll(() => section.evaluate(element => element.scrollTop)).toBeGreaterThan(0)
    await expect(page.locator('[data-setting="reduced-motion"]')).toBeInViewport()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  }
})
```

- [ ] **Step 2: Запустить test и подтвердить исходный дефект**

Run: `npm run test:e2e -- e2e/b8-ui-settings.spec.ts -g "general settings scroll"`
Expected: FAIL на `scrollHeight > clientHeight` или `scrollTop > 0`; исходный `.settings-section` растягивается вместо прокрутки.

- [ ] **Step 3: Ограничить промежуточный grid-item и высоту секции**

В существующем CSS-блоке настроек добавить отдельные правила, не меняя HTML:

```css
.settings-layout>div{min-height:0;overflow:hidden}
.settings-section{height:100%;overflow-y:auto}
```

Сохранить существующие `.settings-pos .pop-body { min-height:0; flex:1; overflow:hidden }`, неподвижные вкладки и `.hidden` для неактивных секций.

- [ ] **Step 4: Прогнать всю спеку настроек**

Run: `npm run test:e2e -- e2e/b8-ui-settings.spec.ts`
Expected: все tests PASS, включая существующие hot apply, JSON round trip и appearance.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-ui-settings.spec.ts
git commit -m "Fix B8 settings section scrolling"
```

---

### Task 2: Семантические акценты социальных ответов

**Files:**
- Modify: `ui-web/e2e/b8-layered-social-scenes.spec.ts`
- Modify: `ui-web/prototypes/city-command-center-v8.html:192,1250,1286,1360`

**Interfaces:**
- Consumes: существующие `npc.actions`, `socialScenePanel(sceneId)`, `openBuilding(sceneId)`.
- Produces: необязательный `action.primary?: boolean`; renderer выдаёт `data-action-role="primary"|"secondary"` и класс `primary` только при `action.primary === true`.

- [ ] **Step 1: Добавить failing test для бара и правительства**

Добавить в `ui-web/e2e/b8-layered-social-scenes.spec.ts`:

```ts
test('answer accents follow action semantics rather than list position', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  const greeting = page.locator('[data-social-action="greeting"]')
  const question = page.locator('[data-social-action="hear-vega"]')
  const accept = page.locator('[data-social-action="accept-work"]')
  await expect(greeting).toHaveAttribute('data-action-role', 'secondary')
  await expect(question).toHaveAttribute('data-action-role', 'secondary')
  await expect(accept).toHaveAttribute('data-action-role', 'primary')
  const neutralStyles = await page.locator('.social-answer-list [data-action-role="secondary"]').evaluateAll(buttons =>
    buttons.map(button => {
      const style = getComputedStyle(button)
      return { border: style.borderColor, color: style.color }
    }),
  )
  expect(new Set(neutralStyles.map(style => `${style.border}|${style.color}`)).size).toBe(1)

  await page.evaluate(() => (window as any).eval(`
    const keeper = socialScenes.bar.npcs.find(npc => npc.id === 'barkeeper');
    keeper.actions = [keeper.actions[2], keeper.actions[0], keeper.actions[1]];
    openBuilding('bar');
  `))
  await expect(page.locator('[data-social-action="greeting"]')).toHaveAttribute('data-action-role', 'secondary')
  await expect(page.locator('[data-social-action="accept-work"]')).toHaveAttribute('data-action-role', 'primary')

  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('[data-social-action="deliver-package"]')).toHaveAttribute('data-action-role', 'primary')
})
```

- [ ] **Step 2: Запустить test и подтвердить отсутствие семантики**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts -g "answer accents"`
Expected: FAIL, потому что `data-action-role` ещё отсутствует; текущий CSS акцентирует `:last-child`.

- [ ] **Step 3: Добавить признаки действиям и обновить renderer/CSS**

В данных изменить только два action-объекта:

```js
{id:'deliver-package',label:'Передать пакет →',primary:true}
```

```js
{id:'accept-work',label:'Взять сопровождение до Веги →',primary:true}
```

Удалить из существующего CSS:

```css
.social-actions button:last-child{border-color:rgb(var(--accent-rgb)/0.333);color:var(--accent)}
```

Добавить рядом с `.social-answer-list button`:

```css
.social-answer-list button[data-action-role="primary"]{border-color:rgb(var(--accent-rgb)/0.333);color:var(--accent)}
```

В `socialScenePanel` заменить renderer кнопки на:

```js
`<button class="${action.primary?'primary':''}" data-social-action="${action.id}" data-action-role="${action.primary?'primary':'secondary'}" onclick="socialAction('${sceneId}','${action.id}')">${action.label}</button>`
```

Не менять `socialAction`, replies, журнал и выдачу пакета.

- [ ] **Step 4: Прогнать социальную спеку**

Run: `npm run test:e2e -- e2e/b8-layered-social-scenes.spec.ts`
Expected: все tests PASS, включая существующие принятие задания, передачу пакета, компактную геометрию и mobile.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-layered-social-scenes.spec.ts
git commit -m "Use semantic accents for B8 dialogue actions"
```

---

### Task 3: Общая материальная подложка нижнего HUD

**Files:**
- Modify: `ui-web/e2e/b8-material-hud.spec.ts`
- Modify: `ui-web/prototypes/city-command-center-v8.html:370-397`

**Interfaces:**
- Consumes: существующие `data-hud-frame`, `B8UI.apply({ appearance: { frame } })`, `--hud-texture`, `--hud-bevel`, `--hud-surface`, `--hud-rim`, `--hud-corner-radius`, `--hud-shadow`.
- Produces: material background на `.city-bottom` в city/space; DOM и editor API не меняются.

- [ ] **Step 1: Добавить failing test подложки и независимого frame preset**

Добавить в `ui-web/e2e/b8-material-hud.spec.ts`:

```ts
test('dock substrate fills all gaps with the selected race material', async ({ page }) => {
  await page.goto(prototype)
  const dock = page.locator('.city-bottom')
  await expect(dock).toHaveCSS('position', 'absolute')
  const ksi = await dock.evaluate(element => {
    const style = getComputedStyle(element)
    return { image: style.backgroundImage, shadow: style.boxShadow, radius: style.borderTopLeftRadius }
  })
  expect(ksi.image).not.toBe('none')
  expect(ksi.shadow).not.toBe('none')
  expect(ksi.radius).not.toBe('0px')
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'morn' } }))
  const morn = await dock.evaluate(element => getComputedStyle(element).backgroundImage)
  expect(morn).not.toBe(ksi.image)
  await page.evaluate(() => (window as any).enterSpace())
  expect(await dock.evaluate(element => getComputedStyle(element).backgroundImage)).toBe(morn)
  await expect(page.locator('.city-bottom > [data-hud-module]')).toHaveCount(3)
})
```

- [ ] **Step 2: Запустить test и подтвердить плоскую подложку**

Run: `npm run test:e2e -- e2e/b8-material-hud.spec.ts -g "dock substrate"`
Expected: FAIL на `backgroundImage !== 'none'`; текущая `.city-bottom` имеет только плоский background-color.

- [ ] **Step 3: Применить существующие material tokens ко всей полосе**

Заменить текущее правило `.city-bottom,.frame.space-active .city-bottom` в material CSS на:

```css
.city-bottom,.frame.space-active .city-bottom{height:58px;gap:10px;padding:5px 10px;border:1px solid var(--hud-rim);border-radius:var(--hud-corner-radius);background-color:var(--panel);background-image:var(--hud-texture),var(--hud-bevel),var(--hud-surface);box-shadow:var(--hud-shadow),inset 0 1px 0 var(--hud-edge-light),inset 0 0 0 1px var(--hud-edge-dark)}
```

Сохранить последующие правила вложенных модулей, controls, mobile и editor. Новых pseudo-elements и DOM для этой подложки не добавлять.

- [ ] **Step 4: Прогнать material и geometry tests**

Run: `npm run test:e2e -- e2e/b8-material-hud.spec.ts e2e/b8-hud-layout-editor.spec.ts e2e/b8-editor-placement-grid.spec.ts`
Expected: PASS; размеры controls, dock placement и NPC grid сохраняются.

- [ ] **Step 5: Commit**

```bash
git add ui-web/prototypes/city-command-center-v8.html ui-web/e2e/b8-material-hud.spec.ts
git commit -m "Unify B8 dock material substrate"
```

---

### Task 4: Визуальная приёмка и полный регресс

**Files:**
- Verify only: `ui-web/prototypes/city-command-center-v8.html`
- Verify only: `ui-web/e2e/b8-ui-settings.spec.ts`
- Verify only: `ui-web/e2e/b8-layered-social-scenes.spec.ts`
- Verify only: `ui-web/e2e/b8-material-hud.spec.ts`

**Interfaces:**
- Consumes: результаты Tasks 1–3.
- Produces: свежие screenshots и полный регресс; production API не меняется.

- [ ] **Step 1: Сделать целевые screenshots**

Run:

```bash
npm run test:e2e -- e2e/b8-material-hud.spec.ts e2e/b8-layered-social-scenes.spec.ts e2e/b8-ui-settings.spec.ts
```

Дополнительно через Playwright сохранить в `ui-web/test-results/visual/`:

- `b8-polish-ksi-bar-1440.png` и `b8-polish-government-1440.png`;
- `b8-polish-city-1280.png` и `b8-polish-space-1280.png`;
- `b8-polish-settings-top-1440.png`, `b8-polish-settings-bottom-1440.png`;
- `b8-polish-settings-bottom-390.png`.

Expected: команда PASS, все перечисленные PNG существуют.

- [ ] **Step 2: Просмотреть screenshots**

Проверить изображения через media reader: пустые участки HUD не плоские, `greeting` нейтрален, главные контракты различимы, последняя настройка видна после прокрутки, горизонтального clipping нет.

Expected: визуальные дефекты из исходных двух screenshots устранены; новых наложений и обрезанных controls нет. Если найден дефект, вернуться в соответствующую задачу с failing test, не маскировать его screenshot-only правкой.

- [ ] **Step 3: Полный регресс UI-web**

Run: `npm test && npm run test:server && npm run test:e2e`
Expected: все команды завершаются exit code 0, failed tests отсутствуют. Не переносить количество tests из старых прогонов; зафиксировать свежие итоги.

- [ ] **Step 4: Финальная проверка diff и статуса**

Run: `git diff --check HEAD~3..HEAD && git status --short --branch`
Expected: whitespace errors отсутствуют; кроме намеренных untracked test artifacts рабочая копия чистая; показаны три implementation commits после `b3aca71c`.

- [ ] **Step 5: Оставить только правильную preview-ссылку**

В финальном ответе дать:

`[B8](http://localhost:7100/prototypes/city-command-center-v8.html?layout=8V&race=ksi)`

Сообщить три исправления, три commit id и свежие результаты регресса. Временный validation server остановить; постоянный preview lifecycle не запускать вручную.
