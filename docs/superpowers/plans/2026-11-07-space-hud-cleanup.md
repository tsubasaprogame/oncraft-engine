# Space HUD Cleanup Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Убрать дублирующий статусный блок из космического Web HUD и перенести завершение хода в правую часть общей нижней навигации.

**Architecture:** Конфигурируемая панель `space.hud` остаётся пустым контейнером для команд редактора. Общая `UtilityBar` получает правую группу действий и показывает существующее действие `turn/end` только в космосе; стандартный отдельный элемент `space-end-turn` скрывается без изменения Interface Document v1 и реестра команд.

**Tech Stack:** React 19, TypeScript, CSS, Vitest, Testing Library, Playwright.

## Global Constraints

- Меняется только `ui-web` и датированные документы; LWJGL не трогать.
- Render API v1, save API и Interface Document v1 не изменять.
- Планетарный `BottomHud` не изменять.
- Горячую клавишу `Space` и команду `space.endTurn` сохранить.
- Сохранённые пользовательские макеты не мигрировать.
- Не выполнять git commit без отдельного запроса владельца.

---

### Task 1: Общая нижняя навигация

**Files:**
- Create: `ui-web/src/components/shared/UtilityBar.test.tsx`
- Modify: `ui-web/src/components/shared/UtilityBar.tsx`
- Modify: `ui-web/src/App.css`
- Modify: `ui-web/src/ui/schema.ts`
- Modify: `ui-web/src/ui/schema.test.ts`
- Modify: `ui-web/src/ui/LayoutEditor.test.tsx`

**Interfaces:**
- Consumes: `GameState.screen`, `Dispatch`, существующее действие `{ type: 'turn/end' }`.
- Produces: правая группа `.utility-actions` и кнопка `.utility-end-turn` с accessible name `Завершить ход Space`.

- [ ] **Step 1: Write the failing component tests**

Создать `UtilityBar.test.tsx`:

```tsx
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { UtilityBar } from './UtilityBar'

afterEach(cleanup)

describe('UtilityBar', () => {
  it('ends a space turn from the right-hand utility actions', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { container } = render(<UtilityBar state={{ ...initialGameState, screen: 'space' }} dispatch={dispatch} onMenu={vi.fn()} />)

    expect(container.querySelector('.menu-launcher')).not.toBeNull()
    const actions = container.querySelector('.utility-actions')
    expect(actions).not.toBeNull()
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'turn/end' })
  })

  it('does not show end turn on the planet', () => {
    render(<UtilityBar state={{ ...initialGameState, screen: 'planet' }} dispatch={vi.fn()} onMenu={vi.fn()} />)
    expect(screen.queryByRole('button', { name: 'Завершить ход Space' })).not.toBeInTheDocument()
  })
})
```

Добавить в `schema.test.ts` проверку стандартной компоновки:

```ts
const document = createDefaultInterfaceDocument()
expect(document.screens.space.items.find((item) => item.id === 'space-end-turn')?.hidden).toBe(true)
expect(registryIds.commands.has('space.endTurn')).toBe(true)
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `npm test -- src/components/shared/UtilityBar.test.tsx src/ui/schema.test.ts`
Expected: FAIL: `.utility-actions` и новая кнопка отсутствуют; стандартный `space-end-turn` ещё виден.

- [ ] **Step 3: Implement the utility actions and default layout**

В `UtilityBar.tsx` добавить `Navigation` к импорту `lucide-react` и использовать структуру:

```tsx
<nav className="utility-bar" aria-label="Основные разделы">
  <button type="button" className="menu-launcher" onClick={onMenu} aria-label="Открыть меню игры">
    <Menu size={16} /><span>Меню</span><span className="key">Esc</span>
  </button>
  <div className="utility-actions">
    <div className="utility-links">{/* существующий items.map без изменений */}</div>
    {state.screen === 'space' && (
      <button
        type="button"
        className="end-turn-button utility-end-turn"
        aria-label="Завершить ход Space"
        onClick={() => dispatch({ type: 'turn/end' })}
      >
        <Navigation size={16} /><span>Завершить ход</span><span className="key">Space</span>
      </button>
    )}
  </div>
</nav>
```

Скрыть стандартный элемент в `createDefaultInterfaceDocument()`, сохранив его для восстановления через редактор:

```ts
commandItem('space-end-turn', 'space.endTurn', 'space-hud', 15, 13, 4, 1, true),
```

В `LayoutEditor.test.tsx` заменить выбор скрытого стандартного элемента на `Автопилот` в тесте закрытия resize controls.

- [ ] **Step 4: Implement edge-to-edge responsive styling**

В `App.css` задать:

```css
.utility-bar {
  width: calc(100% - 32px);
  max-width: none;
  justify-content: space-between;
}

.utility-actions {
  display: flex;
  align-items: stretch;
  gap: 5px;
  margin-left: auto;
}

.utility-end-turn {
  border-color: var(--accent-muted) !important;
  color: var(--accent-primary) !important;
}

@media (max-width: 850px) {
  .utility-actions { flex: none; }
  .utility-links { flex: none; justify-content: flex-start; }
}
```

Сохранить существующие `display: flex`, отступы, фон и горизонтальную прокрутку `.utility-bar`.

- [ ] **Step 5: Run focused tests**

Run: `npm test -- src/components/shared/UtilityBar.test.tsx src/ui/schema.test.ts src/ui/commands.test.tsx src/ui/LayoutEditor.test.tsx`
Expected: PASS.

### Task 2: Удаление статусного дубликата из космоса

**Files:**
- Modify: `ui-web/src/components/SpaceScreen.tsx`
- Modify: `ui-web/src/components/SpaceScreen.test.tsx`
- Modify: `ui-web/src/App.finalWave.test.tsx`

**Interfaces:**
- Consumes: существующий `SpaceScreenProps.variant`.
- Produces: `SpaceScreen` возвращает `null` для `variant === 'hud'`; остальные variant не меняются.

- [ ] **Step 1: Write the failing regression test**

Добавить в `SpaceScreen.test.tsx`:

```tsx
it('leaves the configurable space HUD to its commands without duplicate ship status', () => {
  const { container } = render(
    <SpaceScreen state={{ ...initialGameState, runtime: 'live', shipName: 'Starter Ship' }} dispatch={vi.fn()} variant="hud" />,
  )

  expect(container).toBeEmptyDOMElement()
  expect(screen.queryByText('Starter Ship')).not.toBeInTheDocument()
  expect(screen.queryByText('Свободный полёт')).not.toBeInTheDocument()
  expect(screen.queryByText('Скорость')).not.toBeInTheDocument()
  expect(screen.queryByRole('meter', { name: 'Корпус' })).not.toBeInTheDocument()
})
```

В `App.finalWave.test.tsx` заменить проверку `320 км/с` в навигационном HUD на:

```ts
expect(screen.queryByText('320 км/с')).not.toBeInTheDocument()
```

и переименовать тест в `does not duplicate installed engine speed in navigation HUD`.

- [ ] **Step 2: Run test to verify it fails**

Run: `npm test -- src/components/SpaceScreen.test.tsx src/App.finalWave.test.tsx`
Expected: FAIL: variant `hud` всё ещё рисует footer и скорость.

- [ ] **Step 3: Remove only the duplicate HUD implementation**

В `SpaceScreen.tsx` удалить импорт `Gauge` и заменить весь `if (variant === 'hud') { ... }` на:

```tsx
if (variant === 'hud') return null
```

Не изменять `BottomHud.tsx`, сцену, радар, оружие и маршрутную геометрию.

- [ ] **Step 4: Run focused tests**

Run: `npm test -- src/components/SpaceScreen.test.tsx src/components/BottomHud.test.tsx src/App.finalWave.test.tsx src/App.test.tsx`
Expected: PASS; планетарный BottomHud остаётся без изменений.

### Task 3: Полная проверка и визуальная приёмка

**Files:**
- Verify only: `ui-web/src/components/shared/UtilityBar.tsx`, `ui-web/src/components/SpaceScreen.tsx`, `ui-web/src/App.css`, `ui-web/src/ui/schema.ts`.

**Interfaces:**
- Consumes: рабочие изменения Tasks 1–2.
- Produces: проверенный Web HUD без обязательных изменений файлов.

- [ ] **Step 1: Run static checks and full unit suite**

Run: `npm test && npm run lint && npm run build`
Expected: все команды завершаются кодом 0.

- [ ] **Step 2: Run browser regression**

Run: `npm run test:e2e`
Expected: все Playwright-тесты проходят.

- [ ] **Step 3: Inspect space, planet, and narrow viewport**

Запустить временный dev-server, проверить в браузере:

- в космосе отсутствуют `Starter Ship`, `LIVE · игровой мир`, серый аватар, свободный полёт и скорость;
- «Меню» находится слева, разделы и «Завершить ход» справа;
- на планете кнопки завершения хода нет, существующий планетарный HUD не изменился;
- клик и `Space` завершают ход ровно один раз;
- при ширине 800 px панель прокручивается горизонтально, без переноса строк.

Остановить временный dev-server перед ответом.

- [ ] **Step 4: Review final diff**

Run: `git diff --check && git status --short`
Expected: нет whitespace-ошибок; в diff только запланированные UI/тестовые файлы и датированные docs. Не коммитить.
