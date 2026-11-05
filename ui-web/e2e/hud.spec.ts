import { expect, test } from '@playwright/test'
import type { Locator, Page } from '@playwright/test'

const scene = (page: Page) => page.getByRole('group', { name: 'Объекты тактической сцены' })
const sceneControl = (page: Page, options: { name: string | RegExp; exact?: boolean }) => (
  typeof options.name === 'string' && options.name.startsWith('Выбрать ')
    ? page.getByRole('button', options).and(page.locator('.space-viewport > .space-object'))
    : page.locator('[data-item-id="space-context-actions"] .layout-command').getByRole('button', options)
)
const radar = (page: Page) => page.getByRole('group', { name: 'Радар' })
const endTurn = (page: Page) => page.getByRole('button', { name: 'Завершить ход Space' })
const registeredCommand = (page: Page, name: string) => page.locator('.layout-command').getByRole('button', { name, exact: true })
const itemCommand = (page: Page, id: string) => page.locator(`[data-item-id="${id}"]`).getByRole('button')

async function landOnEarth(page: Page) {
  await sceneControl(page, { name: 'Маршрут', exact: true }).click()
  await endTurn(page).click()
  await endTurn(page).click()
  await sceneControl(page, { name: 'Сесть' }).click()
}

test('planet, equipment, market, and takeoff loop', async ({ page }) => {
  await page.goto('/')
  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Оборудование' }).click()
  await itemCommand(page, 'planet-module-scanner-mk2').click()
  await registeredCommand(page, 'Купить в трюм').click()
  await expect(page.getByTitle('Кредиты')).toContainText('11 040')
  await expect(page.locator('.equipment-facts dd').last()).toHaveText('0')

  await page.getByRole('tab', { name: 'Корабль' }).click()
  await page.getByRole('tab', { name: 'Сканер', exact: true }).click()
  await itemCommand(page, 'planet-loadout-module-scanner-mk2').click()
  await registeredCommand(page, 'Установить').click()
  await expect(page.getByText('Сканер MK II установлен')).toBeVisible()

  await page.getByRole('tab', { name: 'Товарный рынок' }).click()
  const ticket = page.getByRole('region', { name: 'Ордер на сделку' })
  await itemCommand(page, 'planet-market-commodity-food').click()
  await expect(ticket).toContainText('Тренд: -4%')
  await expect(ticket).toContainText('Легальный товар')
  await page.getByLabel('Количество', { exact: true }).fill('3')
  await expect(page.getByLabel('Количество ползунком', { exact: true })).toHaveValue('3')
  await registeredCommand(page, 'Подтвердить покупку').click()
  await expect(page.getByText('Куплено: Пищевые блоки ×3')).toBeVisible()
  await expect(page.getByTitle('Кредиты')).toContainText('10 920')
  await expect(page.getByLabel('Количество', { exact: true })).toHaveValue('1')
  await expect(page.getByLabel('Количество ползунком', { exact: true })).toHaveValue('1')
  await expect(ticket).toContainText('Склад: 17 · в трюме: 9')

  await registeredCommand(page, 'Взлететь').click()
  await expect(page.getByRole('region', { name: 'Тактическая сцена системы sol' })).toBeVisible()
})

test('communication, scan failure, and independent weapon targets', async ({ page }) => {
  await page.goto('/')
  await sceneControl(page, { name: 'Выбрать Мирка' }).click()
  await expect(sceneControl(page, { name: 'Выбрать Мирка' })).toHaveAttribute('aria-pressed', 'true')
  await expect(radar(page).getByRole('button', { name: 'Выбрать Мирка' })).toHaveAttribute('aria-pressed', 'true')
  await sceneControl(page, { name: 'Связь T' }).click()
  await page.getByRole('button', { name: 'Торговать' }).click()
  await expect(page.getByRole('dialog', { name: 'Торговля с пилотом' })).toBeVisible()
  await page.keyboard.press('Escape')

  await sceneControl(page, { name: 'Выбрать Ржавый' }).click()
  await sceneControl(page, { name: 'Сканер I' }).click()
  await expect(page.getByText('Мощность сканера 55 ниже защиты цели 72')).toBeVisible()
  await page.keyboard.press('Escape')

  await page.keyboard.press('w')
  const laser = itemCommand(page, 'space-weapon-slot-0')
  const missiles = itemCommand(page, 'space-weapon-slot-1')
  await laser.click()
  await sceneControl(page, { name: 'Выбрать Ржавый' }).click()
  await missiles.click()
  await sceneControl(page, { name: 'Выбрать Мирка' }).click()
  await expect(laser).toContainText('Цель: Ржавый')
  await expect(missiles).toContainText('Цель: Мирка')

  await missiles.dblclick()
  await expect(sceneControl(page, { name: 'Выбрать Мирка' })).toHaveAttribute('aria-pressed', 'true')
  await expect(sceneControl(page, { name: 'Выбрать Земля' })).toHaveAttribute('aria-pressed', 'false')
})

test('directed hyperjump and read-only space prices', async ({ page }) => {
  await page.goto('/')
  await expect(scene(page)).toBeVisible()
  await page.getByRole('button', { name: 'Карта M' }).focus()
  await page.keyboard.press('m')
  const map = page.getByRole('dialog', { name: 'Галактическая карта' })
  await map.getByRole('button', { name: /Вега/ }).click()
  await map.getByRole('button', { name: 'Проложить к точке перехода' }).click()
  await endTurn(page).click()
  await endTurn(page).click()
  await sceneControl(page, { name: 'Прыжок' }).click()
  await expect(page.getByText('Прыжок выполнен · прибытие через точку Вега')).toBeVisible()

  await expect(sceneControl(page, { name: 'Выбрать Земля' })).toHaveCount(0)
  await sceneControl(page, { name: 'Выбрать Анклав' }).click()
  await sceneControl(page, { name: 'Цены' }).click()
  await expect(page.getByText('Цены доступны при посадке')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Подтвердить покупку' })).toHaveCount(0)
})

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

async function expectFullyInViewport(page: Page, locator: Locator) {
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
  const centerIsReachable = await locator.evaluate((element) => {
    const rect = element.getBoundingClientRect()
    const hit = document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)
    return hit === element || element.contains(hit)
  })
  expect(centerIsReachable).toBe(true)
}

async function expectLayout(page: Page, controls: Locator[]) {
  await expectDocumentFits(page)
  for (const control of controls) await expectFullyInViewport(page, control)
}

test('pilot trade commits a real two-unit purchase', async ({ page }) => {
  await page.goto('/')
  await sceneControl(page, { name: 'Выбрать Мирка' }).click()
  await sceneControl(page, { name: 'Связь T' }).click()
  await page.getByRole('button', { name: 'Торговать' }).click()
  const dialog = page.getByRole('dialog', { name: 'Торговля с пилотом' })
  await itemCommand(page, 'pilot-market-commodity-food').click()
  await page.getByLabel('Количество', { exact: true }).fill('2')
  await registeredCommand(page, 'Подтвердить покупку').click()

  await expect(page.getByText('Куплено: Пищевые блоки ×2')).toBeVisible()
  await expect(page.getByTitle('Кредиты')).toContainText('12 760')
  await expect(dialog.getByRole('region', { name: 'Ордер на сделку' })).toContainText('Склад: 18 · в трюме: 8')
})

test('extended desktop visual coverage for weapons, overlay, and planet panels', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => {
    if (message.type() === 'error') errors.push(message.text())
  })
  await page.goto('/')

  await registeredCommand(page, 'Оружие W').click()
  const rail = page.getByRole('group', { name: 'Оружие' })
  await expectLayout(page, [rail, registeredCommand(page, 'Все на цель')])
  await page.screenshot({ path: 'test-results/weapon-1440.png', fullPage: true, animations: 'disabled' })

  await page.getByRole('button', { name: 'Карта M' }).click()
  const map = page.getByRole('dialog', { name: 'Галактическая карта' })
  await expectLayout(page, [map, map.getByRole('button', { name: 'Проложить к точке перехода' }), map.getByRole('button', { name: 'Закрыть панель' })])
  await page.screenshot({ path: 'test-results/overlay-map-1440.png', fullPage: true, animations: 'disabled' })
  await page.keyboard.press('Escape')
  await expect(map).toHaveCount(0)
  await page.keyboard.press('Escape')
  await expect(rail).toHaveCount(0)

  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Оборудование' }).click()
  await expect(page.locator('.toast')).toHaveCount(0)
  const catalogue = page.getByRole('region', { name: 'Каталог оборудования' })
  await itemCommand(page, 'planet-module-scanner-mk2').click()
  await expectLayout(page, [page.locator('.planet-mode-content'), catalogue, registeredCommand(page, 'Купить в трюм'), registeredCommand(page, 'Взлететь')])
  await page.screenshot({ path: 'test-results/planet-equipment-1440.png', fullPage: true, animations: 'disabled' })

  await page.getByRole('tab', { name: 'Товарный рынок' }).click()
  const buy = page.getByRole('region', { name: 'Покупка товаров' })
  await itemCommand(page, 'planet-market-commodity-food').click()
  await buy.evaluate((element) => element.scrollIntoView({ block: 'center' }))
  await expectLayout(page, [page.locator('.planet-mode-content'), buy, registeredCommand(page, 'Взлететь')])
  const ticket = page.getByRole('region', { name: 'Ордер на сделку' })
  await ticket.evaluate((element) => element.scrollIntoView({ block: 'center' }))
  await expectLayout(page, [page.locator('.planet-mode-content'), ticket, registeredCommand(page, 'Подтвердить покупку'), registeredCommand(page, 'Взлететь')])
  await page.screenshot({ path: 'test-results/planet-market-1440.png', fullPage: true, animations: 'disabled' })

  await page.getByRole('tab', { name: 'Корабль' }).click()
  const loadout = page.locator('.planet-mode-content')
  await expectLayout(page, [loadout, page.getByRole('tab', { name: 'Оружие 5' }), registeredCommand(page, 'Взлететь')])
  await page.screenshot({ path: 'test-results/planet-loadout-1440.png', fullPage: true, animations: 'disabled' })
  expect(errors).toEqual([])
})

for (const viewport of [{ width: 1024, height: 768 }, { width: 1440, height: 900 }, { width: 1920, height: 1080 }]) {
  test(`desktop layout ${viewport.width}x${viewport.height}`, async ({ page }) => {
    await page.setViewportSize(viewport)
    const errors: string[] = []
    page.on('pageerror', (error) => errors.push(error.message))
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(message.text())
    })
    await page.goto('/')
    await expect(page.locator('.space-viewport')).toBeVisible()
    const dimensions = await page.evaluate(() => ({
      scrollWidth: document.documentElement.scrollWidth,
      width: window.innerWidth,
      scrollHeight: document.documentElement.scrollHeight,
      height: window.innerHeight,
    }))
    expect(dimensions.scrollWidth).toBeLessThanOrEqual(dimensions.width)
    expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.height)
    await page.screenshot({ path: `test-results/space-${viewport.width}.png`, fullPage: true })
    expect(errors).toEqual([])
  })
}

test('keyboard shortcuts select real tools and Escape only closes the overlay', async ({ page }) => {
  await page.goto('/')
  await expect(scene(page)).toBeVisible()
  await page.getByRole('button', { name: 'Карта M' }).focus()
  await page.keyboard.press('w')
  await page.keyboard.press('3')
  await expect(itemCommand(page, 'space-weapon-slot-2')).toHaveAttribute('aria-pressed', 'true')
  await page.keyboard.press('m')
  await expect(page.getByRole('dialog', { name: 'Галактическая карта' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Закрыть панель' })).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByText('Система Сол · свободное пространство')).toBeVisible()
  await sceneControl(page, { name: 'Выбрать Мирка' }).click()
  await page.keyboard.press('t')
  await expect(page.getByRole('dialog', { name: 'Канал связи' })).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(sceneControl(page, { name: 'Выбрать Мирка' })).toBeFocused()

  for (const modifier of ['Control', 'Meta', 'Alt']) {
    await page.keyboard.press(`${modifier}+w`)
    await expect(page.getByRole('dialog')).toHaveCount(0)
  }
})

test('market input captures number and Space keys', async ({ page }) => {
  await page.goto('/')
  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Товарный рынок' }).click()
  await itemCommand(page, 'planet-market-commodity-food').click()
  const quantity = page.getByLabel('Количество', { exact: true })
  await expect(quantity).toBeEnabled()
  await quantity.focus()
  await expect(quantity).toBeFocused()
  await page.keyboard.press('3')
  await expect(quantity).toBeFocused()
  await page.keyboard.press('Space')
  await expect(quantity).toBeFocused()
  await expect(page.getByRole('group', { name: 'Оружие' })).toHaveCount(0)
  await expect(page.getByRole('tab', { name: 'Товарный рынок' })).toHaveAttribute('aria-selected', 'true')

  const all = page.getByRole('tab', { name: 'Все товары' })
  await all.focus()
  await page.keyboard.press('ArrowRight')
  await expect(page.getByRole('tab', { name: 'Продовольствие' })).toBeFocused()
  await expect(page.getByRole('tabpanel', { name: 'Продовольствие' })).toBeVisible()
})

test('reduced motion disables decorative transitions', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/')
  const earth = sceneControl(page, { name: 'Выбрать Земля' })
  const duration = await earth.evaluate((element) => getComputedStyle(element).transitionDuration)
  expect(Number.parseFloat(duration)).toBeLessThanOrEqual(0.01)
})
