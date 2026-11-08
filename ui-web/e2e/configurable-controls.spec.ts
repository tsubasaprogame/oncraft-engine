import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

const layoutItem = (page: Page, screenId: string, id: string) => (
  page.locator(`[data-screen-id="${screenId}"] [data-item-id="${id}"]`)
)
const editorItem = (page: Page, id: string) => page.locator(`.layout-library-list li[data-item-id="${id}"]`)
const itemCommand = (page: Page, id: string) => (
  page.locator(`[data-item-id="${id}"]`).locator('button')
)

async function openEditor(page: Page) {
  await page.getByRole('button', { name: 'Настроить интерфейс', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Готово', exact: true })).toBeVisible()
}

async function finishEditor(page: Page) {
  await page.getByRole('button', { name: 'Готово', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Настроить интерфейс', exact: true })).toBeVisible()
}

async function hideAndRestore(page: Page, screenId: string, id: string) {
  const libraryItem = editorItem(page, id)
  const renderedItem = layoutItem(page, screenId, id)
  await expect(renderedItem).toHaveCount(1)
  await libraryItem.getByRole('button', { name: /^Выбрать / }).click()
  await page.getByRole('button', { name: 'Скрыть', exact: true }).click()
  await expect(libraryItem).toHaveAttribute('data-hidden', 'true')
  await expect(renderedItem).toHaveCount(0)
  await libraryItem.getByRole('button', { name: /^Восстановить / }).click()
  await expect(libraryItem).toHaveAttribute('data-hidden', 'false')
  await expect(renderedItem).toHaveCount(1)
  await expect(renderedItem).toBeVisible()
}

async function landOnEarth(page: Page) {
  await page.locator('[data-item-id="context-route"] button').click()
  await page.getByRole('button', { name: 'Завершить ход Space', exact: true }).click()
  await page.getByRole('button', { name: 'Завершить ход Space', exact: true }).click()
  await page.locator('[data-item-id="context-land"] button').click()
  await expect(page.getByRole('heading', { level: 1, name: 'Космопорт «Восток»' })).toBeVisible()
}

test('planet takeoff is one hideable/restorable active command', async ({ page }) => {
  await page.goto('/?hud=react')
  await landOnEarth(page)
  await openEditor(page)
  await hideAndRestore(page, 'planet', 'planet-takeoff')
  await expect(page.locator('.planet-takeoff')).toHaveCount(0)
  await finishEditor(page)
  await itemCommand(page, 'planet-takeoff').click()
  await expect(page.getByRole('region', { name: 'Тактическая сцена системы sol' })).toBeVisible()
})

test('shop and loadout restore filters, modules, purchase, cargo and install', async ({ page }) => {
  await page.goto('/?hud=react')
  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Оборудование', exact: true }).click()
  await openEditor(page)
  for (const id of ['planet-equipment-category-scanner', 'planet-module-scanner-mk2', 'planet-equipment-buy']) {
    await hideAndRestore(page, 'planet', id)
  }
  await expect(page.locator('.equipment-filter-list button, .equipment-grid button')).toHaveCount(0)
  await finishEditor(page)

  await itemCommand(page, 'planet-equipment-category-scanner').click()
  await itemCommand(page, 'planet-module-scanner-mk2').click()
  await itemCommand(page, 'planet-equipment-buy').click()
  await page.getByRole('dialog', { name: 'Покупка модуля' }).getByRole('button', { name: 'Да', exact: true }).click()
  await expect(page.getByTitle('Кредиты')).toContainText('11 040')
  await expect(page.locator('.equipment-facts dd').last()).toHaveText('0')

  await page.getByRole('tab', { name: 'Корабль', exact: true }).click()
  await itemCommand(page, 'planet-loadout-slot-scanner').click()
  await openEditor(page)
  for (const id of ['planet-loadout-slot-scanner', 'planet-loadout-module-scanner-mk2', 'planet-loadout-install']) {
    await hideAndRestore(page, 'planet', id)
  }
  await expect(page.locator('.loadout-slot-list button, .cargo-module-list button')).toHaveCount(0)
  await finishEditor(page)
  await itemCommand(page, 'planet-loadout-module-scanner-mk2').click()
  await itemCommand(page, 'planet-loadout-install').click()
  await expect(page.getByText('Сканер MK II установлен')).toBeVisible()
  await expect(page.locator('.scanner-power')).toContainText('72')
})

test('market restores category, commodity and confirmation for a real trade', async ({ page }) => {
  await page.goto('/?hud=react')
  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Товарный рынок', exact: true }).click()
  await openEditor(page)
  for (const id of [
    'planet-market-category-food',
    'planet-market-commodity-food',
    'planet-market-quantity',
    'planet-market-quantity-slider',
    'planet-market-confirm',
  ]) {
    await hideAndRestore(page, 'planet', id)
  }
  await expect(page.locator('.commodity-category-tabs button, .commodity-quote')).toHaveCount(0)
  await finishEditor(page)

  await itemCommand(page, 'planet-market-category-food').click()
  await itemCommand(page, 'planet-market-commodity-food').click()
  const quantity = layoutItem(page, 'planet', 'planet-market-quantity').getByRole('spinbutton', { name: 'Количество' })
  const slider = layoutItem(page, 'planet', 'planet-market-quantity-slider').getByRole('slider', { name: 'Количество ползунком' })
  await expect(page.getByRole('slider', { name: 'Количество ползунком' })).toHaveCount(1)
  await expect(slider).toBeEnabled()
  await slider.focus()
  await expect(slider).toBeFocused()
  await page.keyboard.press('ArrowRight')
  await expect(quantity).toHaveValue('2')
  await quantity.fill('3')
  await expect(slider).toHaveValue('3')
  await quantity.fill('2')
  await expect(slider).toHaveValue('2')
  await itemCommand(page, 'planet-market-confirm').click()
  await expect(page.getByText('Куплено: Пищевые блоки ×2')).toBeVisible()
  await expect(page.getByTitle('Кредиты')).toContainText('12 760')
  await expect(page.getByRole('region', { name: 'Ордер на сделку' })).toContainText('Склад: 18 · в трюме: 8')
})

test('market category tablist is naturally keyboard reachable before commodity selection', async ({ page }) => {
  await page.goto('/?hud=react')
  await landOnEarth(page)
  await page.getByRole('tab', { name: 'Товарный рынок', exact: true }).click()
  const all = page.locator('[data-item-id="planet-market-category-all"]').getByRole('tab')
  await expect(all).toHaveAttribute('aria-selected', 'true')
  await expect(all).toHaveAttribute('tabindex', '0')

  let reached = false
  for (let index = 0; index < 20; index += 1) {
    await page.keyboard.press('Tab')
    reached = await all.evaluate((element) => document.activeElement === element)
    if (reached) break
  }
  expect(reached).toBe(true)
  await page.keyboard.press('ArrowRight')
  const food = page.locator('[data-item-id="planet-market-category-food"]').getByRole('tab')
  await expect(food).toBeFocused()
  await expect(food).toHaveAttribute('aria-selected', 'true')
  await expect(food).toHaveAttribute('tabindex', '0')
  await expect(page.getByRole('tabpanel', { name: 'Продовольствие' })).toBeVisible()
})

test('weapon slot and assignment remain single functional registered commands', async ({ page }) => {
  await page.goto('/?hud=react')
  await page.getByRole('button', { name: 'Оружие W', exact: true }).click()
  await expect(layoutItem(page, 'space', 'space-weapon-slot-0')).toHaveCount(1)
  await openEditor(page)
  for (const id of ['space-weapon-slot-0', 'space-weapons-assign-all']) {
    await hideAndRestore(page, 'space', id)
  }
  await expect(page.locator('.weapon-slots button, .weapon-commands button')).toHaveCount(0)
  await finishEditor(page)

  await page.getByRole('button', { name: 'Выбрать Ржавый', exact: true }).and(page.locator('.space-viewport > .space-object')).click()
  await itemCommand(page, 'space-weapons-assign-all').click()
  await itemCommand(page, 'space-weapon-slot-0').click()
  await expect(itemCommand(page, 'space-weapon-slot-0')).toHaveAttribute('aria-pressed', 'true')
  await expect(itemCommand(page, 'space-weapon-slot-0')).toContainText('Цель: Ржавый')
  await expect(itemCommand(page, 'space-weapon-slot-1')).toContainText('Цель: Ржавый')
})

test('overlay close restores once and editing allows natural Tab, Shift+Tab and Escape', async ({ page }) => {
  await page.goto('/?hud=react')
  await page.getByRole('button', { name: 'Карта M', exact: true }).click()
  const dialog = page.getByRole('dialog', { name: 'Галактическая карта' })
  await expect(itemCommand(page, 'map-close')).toBeFocused()
  await openEditor(page)
  await hideAndRestore(page, 'map', 'map-close')
  await expect(page.locator('.overlay-close')).toHaveCount(0)

  const search = page.getByRole('searchbox', { name: 'Поиск элементов' })
  await search.focus()
  let outsideBeforeEntry = await page.evaluateHandle(() => document.activeElement)
  let entered = false
  for (let index = 0; index < 100; index += 1) {
    await outsideBeforeEntry.dispose()
    outsideBeforeEntry = await page.evaluateHandle(() => document.activeElement)
    await page.keyboard.press('Tab')
    entered = await page.evaluate(() => Boolean(document.querySelector('[role="dialog"]')?.contains(document.activeElement)))
    if (entered) break
  }
  expect(entered).toBe(true)
  await expect(dialog).not.toHaveAttribute('aria-modal', 'true')
  await page.keyboard.press('Shift+Tab')
  expect(await outsideBeforeEntry.evaluate((element) => document.activeElement === element)).toBe(true)
  await outsideBeforeEntry.dispose()
  await page.keyboard.press('Tab')
  expect(await page.evaluate(() => Boolean(document.querySelector('[role="dialog"]')?.contains(document.activeElement)))).toBe(true)

  await page.keyboard.press('Escape')
  await expect(dialog).toBeVisible()
  await finishEditor(page)
  await expect(dialog).toBeVisible()
  await expect(dialog).toHaveAttribute('aria-modal', 'true')
  await page.keyboard.press('Escape')
  await expect(dialog).toHaveCount(0)
})
