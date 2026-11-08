import { readFile } from 'node:fs/promises'
import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'

const STORAGE_KEY = 'oncraft-ui-layout:v1'
const spaceLayout = (page: Page) => page.getByTestId('layout-space')
const item = (page: Page, id: string) => page.locator(`[data-screen-id="space"] [data-item-id="${id}"]`).first()
const editorItem = (page: Page, id: string) => page.locator(`.layout-library-list li[data-item-id="${id}"]`)

async function openEditor(page: Page) {
  await page.goto('/?hud=react')
  await page.getByRole('button', { name: 'Настроить интерфейс' }).click()
  await expect(page.getByRole('button', { name: 'Готово' })).toBeVisible()
}

async function selectEditorItem(page: Page, id: string, label: string) {
  await page.getByRole('button', { name: `Выбрать ${label}`, exact: true }).click()
  await expect(page.getByTestId('selected-item')).toBeVisible()
  await expect(spaceLayout(page)).toHaveAttribute('data-layout', new RegExp(`"id":"${id}"`))
}

async function layoutItem(page: Page, id: string) {
  const layout = JSON.parse(await spaceLayout(page).getAttribute('data-layout') ?? '{}')
  return layout.items.find((candidate: { id: string }) => candidate.id === id)
}

async function dragBy(page: Page, locator: Locator, dx: number, dy: number) {
  const box = await locator.boundingBox()
  expect(box).not.toBeNull()
  if (!box) return
  const start = { x: box.x + box.width / 2, y: box.y + box.height / 2 }
  await page.mouse.move(start.x, start.y)
  await page.mouse.down()
  await page.mouse.move(start.x + dx, start.y + dy, { steps: 16 })
  await page.mouse.up()
}

async function dragToGrid(page: Page, locator: Locator, x: number, y: number) {
  const handle = await locator.boundingBox()
  const root = await spaceLayout(page).boundingBox()
  expect(handle).not.toBeNull()
  expect(root).not.toBeNull()
  if (!handle || !root) return
  const start = { x: handle.x + handle.width / 2, y: handle.y + handle.height / 2 }
  await page.mouse.move(start.x, start.y)
  await page.mouse.down()
  await page.mouse.move(root.x + root.width * x / 24, root.y + root.height * y / 16, { steps: 20 })
  await page.mouse.up()
}

async function expectDocumentFits(page: Page) {
  const dimensions = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    scrollHeight: document.documentElement.scrollHeight,
    width: window.innerWidth,
    height: window.innerHeight,
  }))
  expect(dimensions.scrollWidth).toBeLessThanOrEqual(dimensions.width)
  expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.height)
}

async function expectFullLocationWithoutClipping(page: Page) {
  const location = page.locator('.topbar-location strong')
  await expect(location).toHaveText('Система Сол · свободное пространство')
  await expect(location).toBeVisible()
  const metrics = await location.evaluate((element) => {
    const rect = element.getBoundingClientRect()
    const parentRect = element.parentElement!.getBoundingClientRect()
    const range = document.createRange()
    range.selectNodeContents(element)
    const textRect = range.getBoundingClientRect()
    const editorRect = document.querySelector('.layout-editor-workspace')?.getBoundingClientRect()
    const occludedByEditor = Boolean(editorRect
      && textRect.right > editorRect.left
      && textRect.left < editorRect.right
      && textRect.bottom > editorRect.top
      && textRect.top < editorRect.bottom)
    return {
      clientWidth: element.clientWidth,
      scrollWidth: element.scrollWidth,
      clientHeight: element.clientHeight,
      scrollHeight: element.scrollHeight,
      left: rect.left,
      right: rect.right,
      parentLeft: parentRect.left,
      parentRight: parentRect.right,
      occludedByEditor,
    }
  })
  expect(metrics.scrollWidth).toBeLessThanOrEqual(metrics.clientWidth + 1)
  expect(metrics.scrollHeight).toBeLessThanOrEqual(metrics.clientHeight + 1)
  expect(metrics.left).toBeGreaterThanOrEqual(metrics.parentLeft - 1)
  expect(metrics.right).toBeLessThanOrEqual(metrics.parentRight + 1)
  expect(metrics.occludedByEditor).toBe(false)
}

async function expectInViewportAndReachable(locator: Locator, reachable = true) {
  await expect(locator).toBeVisible()
  const box = await locator.boundingBox()
  const viewport = locator.page().viewportSize()
  expect(box).not.toBeNull()
  expect(viewport).not.toBeNull()
  if (!box || !viewport) return
  expect(box.x).toBeGreaterThanOrEqual(0)
  expect(box.y).toBeGreaterThanOrEqual(0)
  expect(box.x + box.width).toBeLessThanOrEqual(viewport.width + 1)
  expect(box.y + box.height).toBeLessThanOrEqual(viewport.height + 1)
  if (reachable) {
    expect(await locator.evaluate((element) => {
      const rect = element.getBoundingClientRect()
      const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)
      return hit === element || element.contains(hit)
    })).toBe(true)
  }
}

async function expectLayoutTargets(page: Page, editing: boolean) {
  const panels = page.locator('[data-screen-id="space"] [data-kind="panel"][data-parent-id=""]')
  for (const panel of await panels.all()) await expectInViewportAndReachable(panel, false)

  for (const command of await page.locator('[data-screen-id="space"] .layout-command:visible').all()) {
    await expectInViewportAndReachable(command, !editing)
    if (editing) {
      expect(await command.evaluate((element) => {
        const rect = element.getBoundingClientRect()
        const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)
        return Boolean(hit?.closest('.layout-editor-workspace')) || hit === element || element.contains(hit)
      })).toBe(true)
    }
  }
}

test('keyboard editing suppresses gameplay, supports undo/redo, and restores map hotkeys', async ({ page }) => {
  await openEditor(page)
  await selectEditorItem(page, 'space-map', 'Карта M')
  const inspector = page.getByTestId('selected-item')
  await expect(inspector).toHaveAttribute('data-x', '0')

  await page.keyboard.press('Space')
  await page.keyboard.press('w')
  await page.keyboard.press('m')
  await page.keyboard.press('3')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByRole('group', { name: 'Оружие' })).toHaveCount(0)
  await expect(page.getByTitle('Игровой ход')).toContainText('Ход 12')

  await page.keyboard.press('ArrowRight')
  await expect(inspector).toHaveAttribute('data-x', '1')
  await page.keyboard.press('Control+z')
  await expect(inspector).toHaveAttribute('data-x', '0')
  await page.keyboard.press('Control+Shift+z')
  await expect(inspector).toHaveAttribute('data-x', '1')

  await page.getByRole('button', { name: 'Готово', exact: true }).click()
  await page.keyboard.press('m')
  await expect(page.getByRole('dialog', { name: 'Галактическая карта' })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('real pointer drag and resize update panel geometry', async ({ page }) => {
  await openEditor(page)
  const panel = item(page, 'space-context-weapon')
  expect(await layoutItem(page, 'space-context-weapon')).toMatchObject({ x: 20, y: 10, width: 4, height: 2 })

  await dragBy(page, panel.locator(':scope > .layout-drag-handle'), 0, -104)
  await expect.poll(async () => layoutItem(page, 'space-context-weapon')).toMatchObject({ x: 20, y: 8, width: 4, height: 2 })

  await dragBy(page, panel.locator(':scope > [data-layout-resize-handle="se"]'), -64, 0)
  await expect.poll(async () => layoutItem(page, 'space-context-weapon')).toMatchObject({ x: 20, y: 8, width: 3, height: 2 })
  await expect(page.locator('.layout-editor-notice')).toHaveCount(0)
})

test('real pointer reparents a compatible command and detaches it to the workspace', async ({ page }) => {
  await openEditor(page)
  const command = item(page, 'space-weapons-toggle')
  await expect(command).toHaveAttribute('data-kind', 'command')

  await dragToGrid(page, command.locator(':scope > .layout-drag-handle'), 10.5, 13.5)
  await expect.poll(async () => (await layoutItem(page, 'space-weapons-toggle')).parentId).toBe('space-hud')
  expect(await layoutItem(page, 'space-hud')).toMatchObject({ x: 0, y: 12, width: 24, height: 2 })

  await dragToGrid(page, command.locator(':scope > .layout-drag-handle'), 1.5, 6.5)
  await expect.poll(async () => (await layoutItem(page, 'space-weapons-toggle')).parentId).toBeNull()
  expect(await layoutItem(page, 'space-weapons-toggle')).toMatchObject({ x: 1, y: 6 })
})

test('library search hides and restores a required command', async ({ page }) => {
  await openEditor(page)
  await page.getByRole('searchbox', { name: 'Поиск элементов' }).fill('Карта M')
  await expect(editorItem(page, 'space-map')).toHaveAttribute('data-hidden', 'false')
  await expect(page.locator('.layout-library-list li')).toHaveCount(1)
  await page.getByRole('button', { name: 'Выбрать Карта M', exact: true }).click()
  await page.getByRole('button', { name: 'Скрыть', exact: true }).click()

  await expect(editorItem(page, 'space-map')).toHaveAttribute('data-hidden', 'true')
  await expect(spaceLayout(page)).toHaveAttribute('data-hidden-count', '1')
  await expect(page.locator('[data-screen-id="space"] [data-item-id="space-map"]')).toHaveCount(0)
  await page.getByRole('button', { name: 'Восстановить Карта M', exact: true }).click()
  await expect(editorItem(page, 'space-map')).toHaveAttribute('data-hidden', 'false')
  await expect(page.locator('[data-screen-id="space"] [data-item-id="space-map"]')).toBeVisible()
  await expect(spaceLayout(page)).toHaveAttribute('data-hidden-count', '0')
})

test('toolbar undo/redo and both confirmed resets preserve their scopes', async ({ page }) => {
  await openEditor(page)
  await selectEditorItem(page, 'space-map', 'Карта M')
  const inspector = page.getByTestId('selected-item')
  await page.keyboard.press('ArrowRight')
  await expect(inspector).toHaveAttribute('data-x', '1')
  await page.getByRole('button', { name: 'Отменить', exact: true }).click()
  await expect(inspector).toHaveAttribute('data-x', '0')
  await page.getByRole('button', { name: 'Повторить', exact: true }).click()
  await expect(inspector).toHaveAttribute('data-x', '1')

  await page.getByLabel('Тема интерфейса').selectOption('minimal')

  await page.getByRole('button', { name: 'Готово', exact: true }).click()
  await page.keyboard.press('m')
  const map = page.getByRole('dialog', { name: 'Галактическая карта' })
  await expect(map).toBeVisible()
  await page.getByRole('button', { name: 'Настроить интерфейс' }).click()
  await page.getByRole('button', { name: 'Выбрать Галактическая карта', exact: true }).click()
  await expect(inspector).toHaveAttribute('data-width', '24')
  await page.getByRole('button', { name: 'Изменить размер', exact: true }).click()
  await page.getByRole('spinbutton', { name: 'Ширина', exact: true }).fill('23')
  await page.getByRole('button', { name: 'Применить размер', exact: true }).click()
  await expect(inspector).toHaveAttribute('data-width', '23')
  const customizedMap = await page.getByTestId('layout-map').getAttribute('data-layout')
  await page.getByRole('button', { name: 'Готово', exact: true }).click()
  await map.getByRole('button', { name: 'Закрыть панель' }).click()

  await page.getByRole('button', { name: 'Настроить интерфейс' }).click()
  await selectEditorItem(page, 'space-map', 'Карта M')
  await page.getByRole('button', { name: 'Сбросить экран', exact: true }).click()
  await page.getByRole('dialog', { name: 'Сброс экрана' }).getByRole('button', { name: 'Подтвердить сброс' }).click()
  await expect(inspector).toHaveAttribute('data-x', '0')
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', 'minimal')

  await page.getByRole('button', { name: 'Готово', exact: true }).click()
  await page.keyboard.press('m')
  await expect(page.getByTestId('layout-map')).toHaveAttribute('data-layout', customizedMap ?? '')
  await map.getByRole('button', { name: 'Закрыть панель' }).click()
  await page.getByRole('button', { name: 'Настроить интерфейс' }).click()
  await selectEditorItem(page, 'space-map', 'Карта M')
  await page.keyboard.press('ArrowRight')
  await expect(inspector).toHaveAttribute('data-x', '1')
  await page.getByRole('button', { name: 'Сбросить интерфейс', exact: true }).click()
  await page.getByRole('dialog', { name: 'Сброс интерфейса' }).getByRole('button', { name: 'Подтвердить сброс' }).click()
  await expect(inspector).toHaveAttribute('data-x', '0')
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', 'tactical')
})

test('customized document and theme survive autosave and reload', async ({ page }) => {
  await openEditor(page)
  await selectEditorItem(page, 'space-map', 'Карта M')
  await page.keyboard.press('ArrowRight')
  await expect(page.getByTestId('selected-item')).toHaveAttribute('data-x', '1')
  await page.getByLabel('Тема интерфейса').selectOption('minimal')
  const serialized = await spaceLayout(page).getAttribute('data-layout')

  await expect.poll(() => page.evaluate((key) => {
    const value = localStorage.getItem(key)
    return value ? JSON.stringify(JSON.parse(value).screens.space) : null
  }, STORAGE_KEY)).toBe(serialized)
  await page.reload()
  await expect(spaceLayout(page)).toHaveAttribute('data-layout', serialized ?? '')
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', 'minimal')
  await expect(page.getByRole('button', { name: 'Настроить интерфейс' })).toBeVisible()
})

test('browser export downloads valid JSON and import restores it', async ({ page }) => {
  await openEditor(page)
  await selectEditorItem(page, 'space-map', 'Карта M')
  await page.keyboard.press('ArrowRight')
  await expect(page.getByTestId('selected-item')).toHaveAttribute('data-x', '1')
  await page.getByLabel('Тема интерфейса').selectOption('minimal')
  const expected = await spaceLayout(page).getAttribute('data-layout')

  const downloadEvent = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Экспорт', exact: true }).click()
  const download = await downloadEvent
  expect(download.suggestedFilename()).toBe('oncraft-interface-v1.json')
  const path = await download.path()
  expect(path).not.toBeNull()
  if (!path) return
  const exported = JSON.parse(await readFile(path, 'utf8'))
  expect(exported.version).toBe(1)
  expect(exported.themeId).toBe('minimal')
  expect(JSON.stringify(exported.screens.space)).toBe(expected)

  await page.getByRole('button', { name: 'Сбросить интерфейс', exact: true }).click()
  await page.getByRole('dialog', { name: 'Сброс интерфейса' }).getByRole('button', { name: 'Подтвердить сброс' }).click()
  await expect(spaceLayout(page)).not.toHaveAttribute('data-layout', expected ?? '')
  await page.getByLabel('Импорт интерфейса').setInputFiles({
    name: 'oncraft-interface-v1.json',
    mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify(exported)),
  })
  await expect(spaceLayout(page)).toHaveAttribute('data-layout', expected ?? '')
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', 'minimal')
  await expect(page.locator('.layout-editor-notice')).toHaveCount(0)
})

test('malformed and unsupported imports are atomically rejected', async ({ page }) => {
  await openEditor(page)
  await page.getByLabel('Тема интерфейса').selectOption('minimal')
  const before = await spaceLayout(page).getAttribute('data-layout')
  await expect.poll(() => page.evaluate((key) => localStorage.getItem(key), STORAGE_KEY)).not.toBeNull()
  const autosave = await page.evaluate((key) => localStorage.getItem(key), STORAGE_KEY)
  const input = page.getByLabel('Импорт интерфейса')

  await input.setInputFiles({ name: 'broken.json', mimeType: 'application/json', buffer: Buffer.from('{broken') })
  await expect(page.getByRole('alert')).toHaveText('Некорректная структура файла интерфейса')
  await expect(spaceLayout(page)).toHaveAttribute('data-layout', before ?? '')
  expect(await page.evaluate((key) => localStorage.getItem(key), STORAGE_KEY)).toBe(autosave)

  const unsupported = JSON.parse(autosave ?? '{}')
  unsupported.version = 2
  await input.setInputFiles({
    name: 'future.json',
    mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify(unsupported)),
  })
  await expect(page.getByRole('alert')).toHaveText('Неподдерживаемая версия интерфейса')
  await expect(spaceLayout(page)).toHaveAttribute('data-layout', before ?? '')
  expect(await page.evaluate((key) => localStorage.getItem(key), STORAGE_KEY)).toBe(autosave)
})

test('gameplay commands still work after pointer customization', async ({ page }) => {
  await openEditor(page)
  await dragBy(page, item(page, 'space-context-weapon').locator(':scope > .layout-drag-handle'), 0, -104)
  await expect.poll(async () => (await layoutItem(page, 'space-context-weapon')).y).toBeLessThan(10)
  await page.getByRole('button', { name: 'Готово', exact: true }).click()

  await page.locator('.layout-command').getByRole('button', { name: 'Карта M', exact: true }).click()
  const map = page.getByRole('dialog', { name: 'Галактическая карта' })
  await expect(map).toBeVisible()
  await map.getByRole('button', { name: 'Закрыть панель' }).click()
  await page.getByRole('button', { name: 'Выбрать Мирка' }).and(page.locator('.space-viewport > .space-object')).click()
  await expect(page.getByRole('button', { name: 'Выбрать Мирка' }).and(page.locator('.space-viewport > .space-object'))).toHaveAttribute('aria-pressed', 'true')
})

for (const theme of ['tactical', 'minimal'] as const) {
  for (const viewport of [{ width: 1024, height: 768 }, { width: 1440, height: 900 }, { width: 1920, height: 1080 }]) {
    test(`${theme} editor visual and runtime hit targets ${viewport.width}x${viewport.height}`, async ({ page }) => {
      await page.setViewportSize(viewport)
      const errors: string[] = []
      page.on('pageerror', (error) => errors.push(error.message))
      page.on('console', (message) => {
        if (message.type() === 'error') errors.push(message.text())
      })
      await openEditor(page)
      await page.getByLabel('Тема интерфейса').selectOption(theme)
      await expect(page.getByTestId('game-shell')).toHaveAttribute('data-theme', theme)
      await expectDocumentFits(page)
      await expectInViewportAndReachable(page.locator('.layout-editor-workspace'))
      const toolbar = page.getByRole('toolbar', { name: 'Редактирование интерфейса' })
      for (const control of await toolbar.getByRole('button').all()) {
        await expectInViewportAndReachable(control)
      }
      await expectInViewportAndReachable(page.getByLabel('Тема интерфейса'))
      await expectInViewportAndReachable(page.getByRole('searchbox', { name: 'Поиск элементов' }))
      await expectLayoutTargets(page, true)
      await expectFullLocationWithoutClipping(page)
      await page.screenshot({
        path: `test-results/editor-visual/${theme}-editor-${viewport.width}.png`,
        fullPage: true,
        animations: 'disabled',
      })

      await page.getByRole('button', { name: 'Готово', exact: true }).click()
      await expectDocumentFits(page)
      await expectFullLocationWithoutClipping(page)
      await expectLayoutTargets(page, false)
      expect(errors).toEqual([])
    })
  }
}
