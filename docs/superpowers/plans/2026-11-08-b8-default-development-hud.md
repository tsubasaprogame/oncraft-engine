# B8 Default Development HUD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Открывать B8 по корневому адресу dev-сервера, сохранив React demo и live-клиент доступными по явным маршрутам.

**Architecture:** Vite middleware перенаправляет только `GET`/`HEAD /` на существующий HTML-эталон и сохраняет query. `?hud=react` остаётся явным адресом локального React demo, `?runtime=live` продолжает запускать клиент игрового моста; production middleware не содержит.

**Tech Stack:** TypeScript, Vite 7, Playwright, существующий автономный B8 HTML.

## Global Constraints

- Работа ограничена `ui-web`, его тестами и документацией маршрутов.
- B8 не получает игровых правил и остаётся демонстрационным UI.
- Production `runtime-server`, React-клиент, CoreLib, Render API, сохранения и стенд не изменяются.
- Существующий `city-command-center-v8.html` остаётся единственным эталоном; новые макеты не создаются.
- Все команды выполняются из `ui-web`, если не указан корень репозитория.

---

### Task 1: Корневой dev-маршрут B8

**Files:**
- Create: `ui-web/e2e/b8-default-hud.spec.ts`
- Modify: `ui-web/vite.config.ts`
- Modify: `ui-web/e2e/space-hud-cleanup.spec.ts`
- Modify: `ui-web/e2e/layout-editor.spec.ts`
- Modify: `ui-web/e2e/space-b8.spec.ts`
- Modify: `ui-web/e2e/configurable-controls.spec.ts`
- Modify: `ui-web/e2e/hud.spec.ts`
- Modify: `ui-web/e2e/hud-b8-live.spec.ts`

**Interfaces:**
- Consumes: существующий `/prototypes/city-command-center-v8.html`, React `data-testid="game-shell"`.
- Produces: `/` → B8; `/?hud=react` → React demo; `/?runtime=live` → React live; query B8 сохраняется при перенаправлении.

- [ ] **Step 1: Написать падающие браузерные проверки**

Создать `ui-web/e2e/b8-default-hud.spec.ts`:

```ts
import { expect, test } from '@playwright/test'

test('root opens the canonical B8 HUD without a React shell', async ({ page }) => {
  await page.goto('/')
  await expect(page).toHaveURL(/\/prototypes\/city-command-center-v8\.html$/)
  await expect(page).toHaveTitle('OnCraft — B8 · командный центр')
  await expect(page.locator('.frame')).toBeVisible()
  await expect(page.getByTestId('game-shell')).toHaveCount(0)
})

test('root redirect preserves B8 race and layout parameters', async ({ page }) => {
  await page.goto('/?layout=8V&race=ksi')
  await expect(page).toHaveURL(/\/prototypes\/city-command-center-v8\.html\?layout=8V&race=ksi$/)
  await expect(page.locator('.frame')).toBeVisible()
})

test('explicit React demo route remains available', async ({ page }) => {
  await page.goto('/?hud=react')
  await expect(page.getByTestId('game-shell')).toBeVisible()
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-runtime', 'demo')
})
```

- [ ] **Step 2: Убедиться, что новые проверки падают до реализации**

Run: `npx playwright test e2e/b8-default-hud.spec.ts`
Expected: две проверки корневого B8 FAIL на title/URL, явный React demo PASS.

- [ ] **Step 3: Добавить dev-only middleware**

В `ui-web/vite.config.ts` импортировать тип и объявить plugin перед `defineConfig`:

```ts
import { defineConfig, type Plugin } from "vite"

const b8DefaultDevelopmentHud = (): Plugin => ({
  name: 'b8-default-development-hud',
  configureServer(server) {
    server.middlewares.use((request, response, next) => {
      if (!['GET', 'HEAD'].includes(request.method ?? '')) {
        next()
        return
      }
      const url = new URL(request.url ?? '/', 'http://localhost')
      if (
        url.pathname !== '/'
        || url.searchParams.get('runtime') === 'live'
        || url.searchParams.get('hud') === 'react'
      ) {
        next()
        return
      }
      response.statusCode = 302
      response.setHeader('Location', `/prototypes/city-command-center-v8.html${url.search}`)
      response.end()
    })
  },
})
```

Заменить существующий импорт `defineConfig` на объединённый импорт выше и зарегистрировать plugin первым:

```ts
plugins: [b8DefaultDevelopmentHud(), inspectAttr(), react()],
```

- [ ] **Step 4: Перевести прежние React demo-проверки на явный маршрут**

В шести перечисленных существующих spec-файлах заменить каждый вызов:

```ts
await page.goto('/')
```

на:

```ts
await page.goto('/?hud=react')
```

Не изменять `/?runtime=live` и полные URL multi-client проверок.

- [ ] **Step 5: Запустить новую проверку и прежние React demo-проверки**

Run: `npx playwright test e2e/b8-default-hud.spec.ts e2e/space-hud-cleanup.spec.ts e2e/layout-editor.spec.ts e2e/space-b8.spec.ts e2e/configurable-controls.spec.ts e2e/hud.spec.ts e2e/hud-b8-live.spec.ts`
Expected: все проверки PASS.

- [ ] **Step 6: Закоммитить маршрутизацию**

Из корня репозитория:

```bash
git add ui-web/vite.config.ts ui-web/e2e/b8-default-hud.spec.ts ui-web/e2e/space-hud-cleanup.spec.ts ui-web/e2e/layout-editor.spec.ts ui-web/e2e/space-b8.spec.ts ui-web/e2e/configurable-controls.spec.ts ui-web/e2e/hud.spec.ts ui-web/e2e/hud-b8-live.spec.ts
git commit -m "Make B8 the default development HUD"
```

### Task 2: Документация и полная регрессия

**Files:**
- Modify: `ui-web/README.md:29-34,40-42,68-71`
- Modify: `docs/TD-B8-UI-REFERENCE.md:30-34`

**Interfaces:**
- Consumes: маршруты из Task 1.
- Produces: документированный общий адрес B8 и явные способы открыть React demo/live.

- [ ] **Step 1: Обновить описание режимов**

В `ui-web/README.md` заменить список режимов на:

```md
- **B8 — общий HUD разработки**: `npm run dev`, корневой адрес `/`; автономный макет с демонстрационным состоянием.
- **React demo**: `/?hud=react`; локальный reducer для проверок живого клиента без игрового моста.
- **Игра**: production-сервер на порту `4780` либо `/?runtime=live` в dev-режиме.
```

В разделе работы с макетами указать, что B8 открывается по корневому адресу dev-сервера, а прямой путь `/prototypes/city-command-center-v8.html` сохраняется для явных ссылок и тестов.

В комментарии `npm run test:e2e` заменить «браузерные сценарии demo-режима» на «B8, React demo и live-клиенты». В заключительном абзаце указать: dev-сервер открывает B8 по `/`, React demo доступен по `/?hud=react`, реальная игра — через `play-web.bat`.

- [ ] **Step 2: Обновить адрес визуального эталона**

В `docs/TD-B8-UI-REFERENCE.md` заменить раздел «Открытие» на:

```md
## Открытие

В dev-режиме эталон доступен по корневому адресу:

`http://localhost:7100/`

Прямой путь `/prototypes/city-command-center-v8.html` сохраняется. Прежний React demo открывается через `/?hud=react`, живой клиент игрового моста — через `/?runtime=live` или production-лаунчер.
```

- [ ] **Step 3: Запустить полные проверки**

Run: `node --test prototypes/tests/*.test.cjs && npm test && npm run test:server && npm run lint && npm run build && npm run test:e2e`
Expected: все команды завершаются кодом 0; новый корневой маршрут и все прежние проверки PASS.

- [ ] **Step 4: Проверить визуальный результат и diff**

Открыть `/` в браузере проверки и сделать снимок B8 при 1440×900. Убедиться, что отсутствует React `game-shell`, видна только существующая B8-компоновка. Из корня репозитория выполнить:

```bash
git diff --check
git status --short
```

Expected: нет whitespace-ошибок; изменены только файлы Task 2, пока они не закоммичены.

- [ ] **Step 5: Закоммитить документацию**

Из корня репозитория:

```bash
git add ui-web/README.md docs/TD-B8-UI-REFERENCE.md
git commit -m "Document shared B8 development HUD routes"
```
