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

async function expectNoOverlap(first: Locator, second: Locator) {
  const [a, b] = await Promise.all([first.boundingBox(), second.boundingBox()])
  expect(a).not.toBeNull()
  expect(b).not.toBeNull()
  if (!a || !b) return
  const overlapWidth = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x)
  const overlapHeight = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y)
  expect(
    overlapWidth <= 1 || overlapHeight <= 1,
    `${await first.getAttribute('data-item-id')} overlaps ${await second.getAttribute('class')}: ${JSON.stringify(a)} vs ${JSON.stringify(b)}`,
  ).toBe(true)
}

test('B8 live HUD visual acceptance for every shared overlay', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto('/?hud=react')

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
  await page.goto('/?hud=react')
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
    await page.goto('/?hud=react')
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

test('green tactical theme covers space, planet, menu and ship', async ({ page }) => {
  const token = (selector: string, name: string) => page.locator(selector).evaluate(
    (element, property) => getComputedStyle(element).getPropertyValue(property).trim(),
    name,
  )

  for (const viewport of [{ width: 1024, height: 768 }, { width: 1440, height: 900 }]) {
    await page.setViewportSize(viewport)
    await page.goto('/?hud=react')
    const shell = page.getByTestId('game-shell')
    await expect(shell).toHaveAttribute('data-theme', 'tactical')
    await expect.poll(() => token('[data-testid="game-shell"]', '--accent-primary')).toBe('#b7f36b')
    await expectDocumentFits(page)
    await page.screenshot({
      path: `test-results/visual/green-space-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })

    await page.getByRole('button', { name: 'Корабль', exact: true }).click()
    const ship = page.getByRole('dialog', { name: 'Корабль и комплектация' })
    await expectInViewport(page, ship)
    const blueprint = ship.locator('.ship-blueprint canvas')
    await expect(blueprint).toBeVisible()
    await expect.poll(() => token('.ship-blueprint canvas', '--blueprint-stroke-core')).toBe('#d5ffa0')
    await page.screenshot({
      path: `test-results/visual/green-ship-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })
    await page.keyboard.press('Escape')
    await expect(ship).toHaveCount(0)

    await page.getByRole('button', { name: 'Открыть меню игры' }).click()
    const menu = page.getByRole('dialog', { name: 'Меню игры' })
    await expectInViewport(page, menu)
    await page.screenshot({
      path: `test-results/visual/green-menu-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })
    await menu.getByRole('button', { name: /Продолжить/ }).click()
    await expect(menu).toHaveCount(0)

    const contextCommands = page.locator('[data-item-id="space-context-actions"] .layout-command')
    await contextCommands.getByRole('button', { name: 'Маршрут', exact: true }).click()
    const endTurn = page.getByRole('button', { name: 'Завершить ход Space' })
    await endTurn.click()
    await endTurn.click()
    await contextCommands.getByRole('button', { name: 'Сесть' }).click()
    await expect(page.getByRole('button', { name: 'Взлететь' })).toBeVisible()
    await expectDocumentFits(page)

    const planetScreen = page.locator('[data-item-id="planet-screen"]')
    const scene = page.locator('.planet-scene')
    const [screenBox, sceneBox] = await Promise.all([planetScreen.boundingBox(), scene.boundingBox()])
    expect(screenBox).not.toBeNull()
    expect(sceneBox).not.toBeNull()
    expect(sceneBox!.height).toBeGreaterThan(screenBox!.height * 0.75)
    for (const id of ['spaceport', 'bar', 'archive']) {
      const command = page.locator(`[data-item-id="planet-facility-${id}"]`)
      await expectInViewport(page, command)
      await expectNoOverlap(command, page.locator('.rail-title'))
      await expectNoOverlap(command, page.locator('.planet-note'))
      await expectNoOverlap(command, page.locator('.planet-heading'))
    }
    await expectNoOverlap(page.locator('[data-item-id="planet-primary"]'), page.locator('.planet-heading'))
    await expectNoOverlap(page.locator('[data-item-id="planet-primary"]'), page.locator('.facility-focus > div'))
    await expectNoOverlap(page.locator('[data-item-id="planet-dialogue"]'), page.locator('.npc-title'))
    await expectNoOverlap(page.locator('[data-item-id="planet-dialogue"]'), page.locator('.npc-panel blockquote'))
    await expectNoOverlap(page.locator('[data-item-id="planet-dialogue"]'), page.locator('.local-quest h2'))
    await expectNoOverlap(page.locator('[data-item-id="planet-dialogue"]'), page.locator('.local-quest p'))
    await expectNoOverlap(page.locator('[data-item-id="planet-city-route"]'), page.locator('.local-quest h2'))
    await expectNoOverlap(page.locator('[data-item-id="planet-city-route"]'), page.locator('.local-quest p'))

    for (const id of ['planet-mode-port', 'planet-mode-equipment', 'planet-mode-market', 'planet-mode-ship', 'planet-facility-spaceport', 'planet-primary', 'planet-diagnostics', 'planet-dialogue', 'planet-city-route']) {
      const overflow = await page.locator(`[data-item-id="${id}"] > button`).evaluate((button) => ({
        horizontal: button.scrollWidth - button.clientWidth,
        vertical: button.scrollHeight - button.clientHeight,
        label: (button.querySelector('span')?.scrollWidth ?? 0) - (button.querySelector('span')?.clientWidth ?? 0),
      }))
      expect(overflow.horizontal, `${id} horizontal overflow`).toBeLessThanOrEqual(1)
      expect(overflow.vertical, `${id} vertical overflow`).toBeLessThanOrEqual(1)
      expect(overflow.label, `${id} label overflow`).toBeLessThanOrEqual(1)
    }

    await expectNoOverlap(page.locator('[data-item-id="planet-dialogue"]'), page.locator('.toast'))
    await expectNoOverlap(page.locator('[data-item-id="planet-city-route"]'), page.locator('.toast'))
    await page.screenshot({
      path: `test-results/visual/green-planet-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })
  }

  const shell = page.getByTestId('game-shell')
  const layoutBefore = await page.getByTestId('layout-planet').getAttribute('data-layout')
  await page.getByRole('button', { name: 'Настроить интерфейс' }).click()
  const themeSelect = page.getByLabel('Тема интерфейса')
  await themeSelect.selectOption('minimal')
  await expect(shell).toHaveAttribute('data-theme', 'minimal')
  await expect.poll(() => token('[data-testid="game-shell"]', '--accent-primary')).toBe('#175fcc')
  await themeSelect.selectOption('tactical')
  await expect(shell).toHaveAttribute('data-theme', 'tactical')
  await expect.poll(() => token('[data-testid="game-shell"]', '--accent-primary')).toBe('#b7f36b')
  await expect(page.getByTestId('layout-planet')).toHaveAttribute('data-layout', layoutBefore ?? '')
  await page.getByRole('button', { name: 'Готово', exact: true }).click()
})
