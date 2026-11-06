import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'

async function expectInViewport(page: Page, locator: Locator) {
  await expect(locator).toBeVisible()
  const box = await locator.boundingBox()
  const viewport = page.viewportSize()
  expect(box).not.toBeNull()
  expect(viewport).not.toBeNull()
  if (!box || !viewport) return
  expect(box.x).toBeGreaterThanOrEqual(0)
  expect(box.y).toBeGreaterThanOrEqual(0)
  expect(box.x + box.width).toBeLessThanOrEqual(viewport.width + 1)
  expect(box.y + box.height).toBeLessThanOrEqual(viewport.height + 1)
}

async function expectDocumentFits(page: Page) {
  const dimensions = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    width: window.innerWidth,
    scrollHeight: document.documentElement.scrollHeight,
    height: window.innerHeight,
  }))
  expect(dimensions.scrollWidth).toBeLessThanOrEqual(dimensions.width)
  expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.height)
}

test('B8 live HUD visual acceptance for every shared overlay', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/')

  await page.getByRole('button', { name: 'Корабль', exact: true }).click()
  const ship = page.getByRole('dialog', { name: 'Корабль и комплектация' })
  await expectInViewport(page, ship)
  await expect(ship.getByTestId('ship-loadout')).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/b8-live-ship-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.getByRole('button', { name: /^Инвентарь/ }).click()
  const inventory = page.getByRole('dialog', { name: 'Инвентарь' })
  await expectInViewport(page, inventory)
  await expect(inventory.getByTestId('inventory-panel')).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/b8-live-inventory-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.keyboard.press('/')
  const search = page.getByRole('dialog', { name: 'Поиск' })
  await search.getByRole('searchbox', { name: 'Поиск' }).fill('Вега')
  await search.getByRole('button', { name: 'В заметки: Вега' }).click()
  await expectInViewport(page, search)
  await expect(search.getByRole('button', { name: 'Удалить заметку: Вега' })).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/b8-live-search-notes-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.getByRole('button', { name: 'Новости', exact: true }).click()
  const news = page.getByRole('dialog', { name: 'Новости' })
  await news.locator('.news-button').first().click()
  await expectInViewport(page, news)
  await expect(news.getByRole('button', { name: /В заметки: Транспортный совет/ })).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/b8-live-news-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.keyboard.press('j')
  const journal = page.getByRole('dialog', { name: 'Журнал заданий' })
  await expectInViewport(page, journal)
  await journal.getByRole('button', { name: /Сигнал над Вегой/ }).click()
  await expect(journal.getByRole('heading', { name: 'Сигнал над Вегой' })).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/b8-live-journal-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.keyboard.press('m')
  const map = page.getByRole('dialog', { name: 'Галактическая карта' })
  await expectInViewport(page, map)
  await page.screenshot({ path: 'test-results/visual/b8-live-galaxy-2d-1440.png', fullPage: true, animations: 'disabled' })
  await map.getByRole('button', { name: '3D', exact: true }).click()
  await expect(map.locator('.galaxy-map')).toHaveAttribute('data-view', '3d')
  await page.waitForTimeout(700)
  await page.screenshot({ path: 'test-results/visual/b8-live-galaxy-3d-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')

  await page.keyboard.press('Escape')
  await page.keyboard.press('Escape')
  const menu = page.getByRole('dialog', { name: 'Меню игры' })
  await expectInViewport(page, menu)
  await expect(menu.getByRole('button', { name: /Сохранить игру/ })).toBeDisabled()
  await page.screenshot({ path: 'test-results/visual/b8-live-radial-1440.png', fullPage: true, animations: 'disabled' })
  await menu.getByRole('button', { name: /Настройки/ }).click()

  const settings = page.getByRole('dialog', { name: 'Настройки' })
  await expectInViewport(page, settings)
  await page.screenshot({ path: 'test-results/visual/b8-live-settings-1440.png', fullPage: true, animations: 'disabled' })
  await settings.getByLabel('Масштаб интерфейса').selectOption('110')
  await expect(page.getByTestId('game-shell')).toHaveCSS('zoom', '1.1')
  await settings.getByLabel('Уменьшить анимацию').check()
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-reduced-motion', 'true')
  await expectDocumentFits(page)
  expect(errors).toEqual([])
})

test('shared B8 overlays work in space and on planet', async ({ page }) => {
  const overlays = [
    ['Новости', 'Новости'],
    ['Пилот P', 'Пилот'],
    ['Поиск /', 'Поиск'],
    ['Корабль', 'Корабль и комплектация'],
    ['Инвентарь I', 'Инвентарь'],
    ['Журнал J', 'Журнал заданий'],
    ['Галактика M', 'Галактическая карта'],
  ] as const

  const expectSharedOverlays = async () => {
    for (const [buttonName, dialogName] of overlays) {
      await page.getByRole('button', { name: buttonName, exact: true }).click()
      const dialog = page.getByRole('dialog', { name: dialogName })
      await expectInViewport(page, dialog)
      await page.keyboard.press('Escape')
      await expect(dialog).toHaveCount(0)
    }
  }

  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/')
  await expectSharedOverlays()

  const contextCommands = page.locator('[data-item-id="space-context-actions"] .layout-command')
  await contextCommands.getByRole('button', { name: 'Маршрут', exact: true }).click()
  const endTurn = page.getByRole('button', { name: 'Завершить ход Space' })
  await endTurn.click()
  await endTurn.click()
  await contextCommands.getByRole('button', { name: 'Сесть' }).click()
  await expect(page.getByRole('button', { name: 'Взлететь' })).toBeVisible()
  await expectSharedOverlays()
  await expectDocumentFits(page)
})


test('player profile fits both desktop sizes', async ({ page }) => {
  for (const viewport of [{ width: 1024, height: 768 }, { width: 1440, height: 900 }]) {
    await page.setViewportSize(viewport)
    await page.goto('/')
    const playerButton = page.getByRole('button', { name: 'Пилот P', exact: true })
    await expect(playerButton).toBeVisible()
    await playerButton.click()

    const player = page.getByRole('dialog', { name: 'Пилот' })
    await expectInViewport(page, player)
    await expect(player.getByTestId('player-panel')).toBeVisible()
    await expect(player.getByRole('heading', { name: 'Рейнджер' })).toBeVisible()
    await expect(player.getByText('+32')).toBeVisible()
    await expect(player.getByText('−15')).toBeVisible()
    await page.screenshot({
      path: `test-results/visual/player-profile-live-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })
    await expectDocumentFits(page)
    await page.keyboard.press('Escape')
    await expect(player).toHaveCount(0)

    await page.keyboard.press('p')
    await expectInViewport(page, player)
    await page.keyboard.press('Escape')
    await expect(player).toHaveCount(0)
  }
})
