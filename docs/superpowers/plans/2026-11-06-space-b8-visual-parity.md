# Space B8 Visual Parity Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Перенести зелёный визуальный язык утверждённого B8 в космический Web HUD без изменения игрового поведения.

**Architecture:** Палитра находится в существующей теме `tactical`; космический skin изолируется в новом `space-b8.css`, загружаемом после базовой геометрии. React разметка меняется только для служебной подписи радара; состояние, команды и render contract остаются прежними.

**Tech Stack:** React 19, TypeScript, CSS, Vitest, Testing Library, Playwright, Vite.

## Global Constraints

- Эталон: `ui-web/prototypes/city-command-center-v8.html`, акцент `#b7f36b`, фон `#0b0e0a`/`#0d100c`.
- `FlightSession`, render contract, reducer, команды, save v1 и игровые правила не меняются.
- Светлая тема `minimal` не меняется.
- В live не добавляются макетные значения, новости, цели или характеристики.
- Настраиваемые LayoutRenderer-панели и редактор компоновки продолжают работать.
- Коммиты и push не выполняются без отдельной команды владельца.

---

### Task 1: Зелёные токены B8

**Files:**
- Modify: `ui-web/src/ui/themes.test.tsx`
- Modify: `ui-web/src/themes/tactical.css`

**Interfaces:**
- Consumes: существующие semantic CSS custom properties темы `tactical`.
- Produces: `--accent-primary: #b7f36b`, тёмные зеленоватые поверхности и компактные радиусы для всех экранов tactical.

- [ ] **Step 1: Write the failing test**

Добавить в `describe('semantic theme tokens')`:

```tsx
it('uses the approved B8 green palette without changing minimal', () => {
  expect(tacticalSource).toContain('--accent-primary: #b7f36b;')
  expect(tacticalSource).toContain('--surface-page: #0d100c;')
  expect(tacticalSource).toContain('--surface-scene: #0b0e0a;')
  expect(tacticalSource).toContain('--radius-panel: 5px;')
  expect(tacticalSource).toContain('--radius-control: 3px;')
  expect(minimalSource).toContain('--accent-primary: #175fcc;')
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `npm test -- src/ui/themes.test.tsx`
Expected: FAIL, потому что tactical всё ещё содержит голубые `oklch` и радиусы `14px`/`8px`.

- [ ] **Step 3: Write minimal implementation**

В `tactical.css` заменить палитру поверхностей, текста, линий, акцента и эффектов на B8. Обязательная основа:

```css
--surface-page: #0d100c;
--surface-chrome: #10170f;
--surface-panel: rgb(16 23 15 / 96%);
--surface-raised: #142014;
--surface-active: rgb(183 243 107 / 7%);
--surface-scene: #0b0e0a;
--surface-scene-raised: #10170f;
--text-primary: #edf2e9;
--text-secondary: #b2bdb0;
--text-muted: #8d988a;
--text-on-accent: #10170f;
--text-selection: #10170f;
--text-scene: #edf2e9;
--text-scene-secondary: #b2bdb0;
--border-default: rgb(237 242 233 / 13%);
--border-active: #b7f36b;
--border-overlay: rgb(183 243 107 / 40%);
--accent-primary: #b7f36b;
--accent-primary-hover: #d5ffa0;
--accent-muted: rgb(183 243 107 / 40%);
--radius-panel: 5px;
--radius-control: 3px;
```

Остальные semantic tokens сохранить, переведя glass, scene glow и shadows в ту же зелёную гамму. Danger остаётся красным, resource может остаться тёплым.

- [ ] **Step 4: Run test to verify it passes**

Run: `npm test -- src/ui/themes.test.tsx`
Expected: PASS, включая существующие проверки semantic tokens и выбора темы.

- [ ] **Step 5: Checkpoint**

Run: `git diff -- ui-web/src/themes/tactical.css ui-web/src/ui/themes.test.tsx`
Expected: только палитра tactical и новый тест; `minimal.css` отсутствует в diff.

---

### Task 2: Компактный космический skin и подпись радара

**Files:**
- Create: `ui-web/src/styles/space-b8.css`
- Modify: `ui-web/src/App.css`
- Modify: `ui-web/src/components/space/Radar.tsx`
- Modify: `ui-web/src/components/SpaceScreen.test.tsx`
- Modify: `ui-web/src/ui/themes.test.tsx`

**Interfaces:**
- Consumes: существующие классы `.topbar`, `.resource`, `.space-viewport`, `.space-object`, `.radar`, `.context-actions`, `.bottom-hud`, `.weapon-rail` и состояние `selectedId`.
- Produces: B8 skin после базовой геометрии; внутри радара `<span className="radar-caption" aria-hidden="true">РАДАР · {targets.filter(...).length}</span>`.

- [ ] **Step 1: Write failing tests**

В `SpaceScreen.test.tsx` добавить:

```tsx
it('labels the compact radar with the real number of contacts', () => {
  render(<SpaceScreen state={initialGameState} dispatch={vi.fn()} />)
  const radar = screen.getByRole('group', { name: 'Радар' })
  expect(radar.querySelector('.radar-caption')).toHaveTextContent(
    `РАДАР · ${initialGameState.targets.filter((target) => target.inRadar).length}`,
  )
})
```

В `themes.test.tsx` импортировать skin и включить в проверку отсутствия хаотичных локальных цветов:

```tsx
import spaceB8Source from '../styles/space-b8.css?raw'
import appSource from '../App.css?raw'
// В массив проверки добавить spaceB8Source.
expect(appSource.indexOf("@import './styles/space.css';")).toBeLessThan(
  appSource.indexOf("@import './styles/space-b8.css';"),
)
```

Порядок импортов в `App.css` гарантирует, что B8 skin переопределяет базовую геометрию.

- [ ] **Step 2: Run tests to verify they fail**

Run: `npm test -- src/components/SpaceScreen.test.tsx src/ui/themes.test.tsx`
Expected: FAIL из-за отсутствия `space-b8.css` и `.radar-caption`.

- [ ] **Step 3: Write minimal implementation**

Создать `space-b8.css` со следующими законченными визуальными правилами, используя semantic tokens:

```css
.topbar {
  height: 54px;
  flex-basis: 54px;
  gap: 16px;
  padding: 7px 20px;
  background: rgb(13 16 12 / 97%);
}

.brand-mark { width: 30px; height: 30px; flex-basis: 30px; border-radius: 50%; }
.brand-name { font-size: 14px; }
.topbar-location strong { font-size: 12px; font-weight: 500; }
.resource-strip { gap: 0; }
.resource {
  min-height: 28px;
  padding: 2px 13px;
  border: 0;
  border-left: 1px solid var(--border-default);
  border-radius: 0;
  background: transparent;
  font-size: 11px;
}
.resource:first-child { border-left: 0; }
.resource svg { width: 13px; height: 13px; color: var(--text-muted); }

.space-hud { background: var(--surface-scene); }
.space-viewport::after {
  position: absolute;
  z-index: 1;
  inset: 0;
  background-image:
    linear-gradient(rgb(183 243 107 / 2%) 1px, transparent 1px),
    linear-gradient(90deg, rgb(183 243 107 / 2%) 1px, transparent 1px),
    radial-gradient(ellipse at center, transparent 48%, rgb(2 6 4 / 58%) 100%);
  background-size: 48px 48px, 48px 48px, auto;
  content: '';
  pointer-events: none;
}
.nebula { opacity: .55; filter: blur(42px); }
.starfield { opacity: .72; }
.space-object { transition: color 160ms ease, filter 160ms ease, transform 160ms ease; }
.space-object:hover { filter: brightness(1.2) drop-shadow(0 0 9px var(--accent-muted)); }
.object-label {
  padding: 3px 8px;
  border-bottom: 1px solid var(--border-default);
  background: var(--surface-glass-label);
}
.object-label strong { font-size: 11px; font-weight: 500; }
.object-label small { font-size: 9px; }
.space-object.selected .object-label { border-color: var(--accent-primary); }
.target-brackets {
  border: 0;
  clip-path: none;
  background:
    linear-gradient(currentColor, currentColor) left top / 17px 1px no-repeat,
    linear-gradient(currentColor, currentColor) left top / 1px 17px no-repeat,
    linear-gradient(currentColor, currentColor) right top / 17px 1px no-repeat,
    linear-gradient(currentColor, currentColor) right top / 1px 17px no-repeat,
    linear-gradient(currentColor, currentColor) left bottom / 17px 1px no-repeat,
    linear-gradient(currentColor, currentColor) left bottom / 1px 17px no-repeat,
    linear-gradient(currentColor, currentColor) right bottom / 17px 1px no-repeat,
    linear-gradient(currentColor, currentColor) right bottom / 1px 17px no-repeat;
}

.radar {
  top: 12px;
  right: 12px;
  width: 148px;
  height: 148px;
  border-color: var(--accent-muted);
  background:
    radial-gradient(circle at center, transparent 0 31%, var(--border-default) 32% 32.5%, transparent 33% 62%, var(--border-default) 63% 63.5%, transparent 64%),
    var(--surface-glass-subtle);
  box-shadow: 0 0 24px rgb(183 243 107 / 5%), inset 0 0 24px rgb(2 6 4 / 65%);
}
.radar-caption {
  position: absolute;
  right: 10px;
  bottom: -20px;
  color: var(--text-muted);
  font-size: 8px;
  letter-spacing: var(--type-label-tracking);
  white-space: nowrap;
}
.radar-target { width: 10px; height: 10px; border: 2px solid var(--surface-scene); }
.radar-target.selected { outline-width: 1px; outline-color: var(--accent-primary); }
.route-line path { stroke-width: .22; filter: drop-shadow(0 0 2px var(--accent-primary)); }

.context-actions {
  bottom: 96px;
  left: 18px;
  gap: 4px;
  padding: 6px;
  border: 1px solid var(--border-default);
  border-left: 1px solid var(--accent-primary);
  border-radius: var(--radius-control);
  background: var(--surface-glass-strong);
}
.action-button,
.primary-button {
  min-height: 31px;
  padding: 5px 10px;
  border-radius: var(--radius-control);
  font-size: 10px;
  font-weight: 500;
}
.primary-button { border-color: var(--accent-muted); background: var(--surface-active); color: var(--accent-primary); }
.primary-button:hover:not(:disabled) { border-color: var(--accent-primary); background: rgb(183 243 107 / 13%); }

.bottom-hud {
  min-height: 78px;
  flex-basis: 78px;
  gap: 14px;
  padding: 7px 20px;
  background: rgb(13 16 12 / 98%);
}
.ship-avatar { width: 40px; height: 40px; border-radius: var(--radius-control); }
.ship-avatar img { width: 34px; }
.ship-vitals { grid-template-columns: 40px 1fr; }
.meter { height: 2px; }
.hud-route-status { padding-left: 14px; }
.hud-route-status strong { font-size: 11px; font-weight: 500; }
.hud-command-bar { gap: 3px; }
.hud-command-bar button {
  min-height: 27px;
  padding: 3px 7px;
  border-color: transparent;
  border-radius: var(--radius-control);
  background: transparent;
  font-size: 10px;
}
.hud-command-bar button:hover:not(:disabled),
.hud-command-bar button[aria-pressed='true'] { border-color: var(--accent-muted); background: var(--surface-active); }
.end-turn-button { min-width: 124px; border-color: var(--accent-muted); color: var(--accent-primary); }

.weapon-rail {
  right: 190px;
  bottom: 14px;
  left: 18px;
  gap: 6px;
  padding: 7px;
  border-color: var(--accent-muted);
  border-radius: var(--radius-control);
  background: var(--surface-glass-strong);
}
.weapon-slots { gap: 4px; }
.weapon-slot {
  min-width: 104px;
  gap: 2px;
  padding: 6px;
  border-radius: var(--radius-control);
  background: rgb(13 19 14 / 88%);
}
.weapon-slot:hover,
.weapon-slot.active { border-color: var(--accent-primary); background: var(--surface-active); }
.weapon-slot strong { font-size: 10px; font-weight: 500; }
.weapon-slot-number,
.weapon-slot small { font-size: 8px; }
.weapon-target,
.weapon-out-of-range { font-size: 9px; }
.weapon-commands button { min-height: 26px; border-radius: var(--radius-control); font-size: 9px; }
.weapon-range { border-color: var(--accent-muted); box-shadow: inset 0 0 24px rgb(183 243 107 / 4%); }

@media (max-width: 1100px) {
  .topbar { padding-inline: 12px; }
  .brand-build { display: none; }
  .resource { padding-inline: 7px; }
  .radar { width: 126px; height: 126px; }
  .bottom-hud { min-height: 76px; flex-basis: 76px; padding-inline: 12px; }
  .weapon-rail { right: 16px; overflow-x: auto; }
}
```

В `Radar.tsx` перед списком целей добавить:

```tsx
<span className="radar-caption" aria-hidden="true">
  РАДАР · {targets.filter((target) => target.inRadar).length}
</span>
```

В `App.css` сразу после `@import './styles/space.css';` добавить:

```css
@import './styles/space-b8.css';
```

Базовая геометрия остаётся в `space.css`; B8 skin загружается после неё и содержит только визуальные переопределения.

- [ ] **Step 4: Run tests to verify they pass**

Run: `npm test -- src/components/SpaceScreen.test.tsx src/ui/themes.test.tsx`
Expected: PASS; выбор целей, маршруты, оружие и semantic tokens не регрессируют.

- [ ] **Step 5: Checkpoint**

Run: `npm run lint`
Expected: PASS без ошибок TypeScript/ESLint.

---

### Task 3: Браузерная приёмка космоса и полный регрессионный прогон

**Files:**
- Create: `ui-web/e2e/space-b8.spec.ts`

**Interfaces:**
- Consumes: работающий App, LayoutRenderer, клавиша `W`, выбор `Мирка`, классы B8 skin.
- Produces: снимки `test-results/visual/space-b8-*`, проверки палитры, отсутствия overflow и браузерных ошибок.

- [ ] **Step 1: Write the failing browser acceptance test**

```ts
import { expect, test } from '@playwright/test'

for (const viewport of [{ width: 1440, height: 900 }, { width: 1024, height: 768 }]) {
  test(`B8 space visual acceptance ${viewport.width}x${viewport.height}`, async ({ page }) => {
    const errors: string[] = []
    page.on('pageerror', (error) => errors.push(error.message))
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(message.text())
    })
    await page.setViewportSize(viewport)
    await page.goto('/')
    await expect(page.getByRole('group', { name: 'Объекты тактической сцены' })).toBeVisible()
    await expect(page.locator('.brand-mark')).toHaveCSS('color', 'rgb(183, 243, 107)')
    await expect(page.locator('.topbar')).toHaveCSS('height', '54px')
    await page.screenshot({ path: `test-results/visual/space-b8-clear-${viewport.width}.png`, fullPage: true, animations: 'disabled' })

    await page.locator('.space-viewport > .space-object').getByRole('button', { name: 'Выбрать Мирка' }).click()
    await expect(page.locator('.space-object.selected .object-label')).toHaveCSS('border-bottom-color', 'rgb(183, 243, 107)')
    await page.keyboard.press('w')
    await expect(page.getByRole('group', { name: 'Оружие' })).toBeVisible()
    await page.screenshot({ path: `test-results/visual/space-b8-weapons-${viewport.width}.png`, fullPage: true, animations: 'disabled' })

    const dimensions = await page.evaluate(() => ({
      scrollWidth: document.documentElement.scrollWidth,
      width: innerWidth,
      scrollHeight: document.documentElement.scrollHeight,
      height: innerHeight,
    }))
    expect(dimensions.scrollWidth).toBeLessThanOrEqual(dimensions.width)
    expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.height)
    expect(errors).toEqual([])
  })
}
```

- [ ] **Step 2: Run browser acceptance and inspect output**

Run: `npx playwright test e2e/space-b8.spec.ts`
Expected: PASS. Если геометрия не проходит, исправить только CSS skin и повторить.

Прочитать все четыре снимка через media viewer. Expected: зелёный B8, отсутствие наложений и переполнения, читаемые цели и оружие.

- [ ] **Step 3: Run full regression**

Run: `npm test && npm run test:e2e && npm run lint && npm run build && git diff --check`
Expected: все проверки PASS; единственное допустимое предупреждение сборки — существующий chunk > 500 kB.

- [ ] **Step 4: Stop temporary server and verify workspace**

Run: `netstat -ano | findstr ":4173" || true`
Expected: пустой вывод; Playwright завершил свой Vite-сервер.

Run: `git status --short`
Expected: изменения перечисленных файлов и заранее существующая незакоммиченная работа; никаких откатов или коммитов.

- [ ] **Step 5: Delivery**

Сообщить владельцу, что перенесены палитра, верхний HUD, сцена, цели, радар, контекстные команды, нижний HUD и оружие. Указать точное число пройденных тестов и честно отделить автоматическую браузерную приёмку от ручной проверки Kotlin live bridge. Оставить preview `ui-web` через стандартную карточку `http://localhost:7100/`.
