import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const utilities = [
  ['news', 'Новости Содружества'],
  ['search', 'Поиск'],
  ['ship', '«Заводной»'],
  ['pilots', 'Пилоты'],
  ['inventory', 'Трюм и хранилище'],
  ['journal', 'Журнал заданий'],
  ['favorites', 'Избранное'],
  ['galaxy', 'Галактическая карта'],
] as const

async function expectCompactCenteredPanel(page: Page, title: string) {
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('#popover .pop-head')).toHaveCount(0)
  await expect(page.locator('#popover .pop-footer')).toHaveCount(0)
  await expect(page.locator('#popover > .close')).toBeVisible()
  await expect(page.locator('#system-place')).toBeVisible()
  await expect(page.locator('#system-place')).toHaveText(`/ ${title}`)

  await expect.poll(async () => {
    const panel = (await page.locator('#popover').boundingBox())!
    const frame = (await page.locator('.frame').boundingBox())!
    return Math.abs(panel.x + panel.width / 2 - (frame.x + frame.width / 2))
  }).toBeLessThan(1)
  await expect.poll(async () => {
    const panel = (await page.locator('#popover').boundingBox())!
    const frame = (await page.locator('.frame').boundingBox())!
    return Math.abs(panel.y + panel.height / 2 - (frame.y + (frame.height - 94) / 2))
  }).toBeLessThan(1)

  const panel = (await page.locator('#popover').boundingBox())!
  const system = (await page.locator('.system').boundingBox())!
  const dock = (await page.locator('.city-dock').boundingBox())!
  expect(panel.y).toBeGreaterThanOrEqual(system.y + system.height + 11)
  expect(panel.y + panel.height).toBeLessThanOrEqual(dock.y - 11)
}

test('utility panels are compact and close on a repeated icon click', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)

  for (const [id, title] of utilities) {
    const button = page.locator(`.utilities [data-utility="${id}"]`)
    await button.click()
    await expectCompactCenteredPanel(page, title)
    await button.click()
    await expect(page.locator('#popover')).toBeHidden()
    await expect(page.locator('#system-place')).toBeHidden()
  }
})

test('panels sharing a position still switch by their actual section id', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('.utilities [data-utility="news"]').click()
  await expect(page.locator('#system-place')).toHaveText('/ Новости Содружества')
  await page.locator('.utilities [data-utility="favorites"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('#system-place')).toHaveText('/ Избранное')
  await page.locator('.utilities [data-utility="favorites"]').click()
  await expect(page.locator('#popover')).toBeHidden()
})

test('menu closes on a repeated click and settings use the compact panel', async ({ page }) => {
  await page.goto(prototype)
  const menu = page.locator('[data-menu-launcher]')

  await menu.click()
  await expect(page.locator('#radial-menu')).toBeVisible()
  await expect(menu).toHaveAttribute('aria-expanded', 'true')
  await menu.click()
  await expect(page.locator('#radial-menu')).toBeHidden()
  await expect(menu).toHaveAttribute('aria-expanded', 'false')

  await menu.click()
  await page.locator('[data-radial-action="settings"]').click()
  await expectCompactCenteredPanel(page, 'Настройки')
  await expect(menu).toHaveAttribute('aria-expanded', 'false')
})

test('short utility content does not stretch to the full available height', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('.utilities [data-utility="news"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect.poll(async () => (await page.locator('#popover').boundingBox())!.height).toBeLessThan(300)
})

test('galaxy view controls stay clear of the floating close button', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('.utilities [data-utility="galaxy"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await page.waitForTimeout(200)
  const close = (await page.locator('#popover > .close').boundingBox())!
  const views = (await page.locator('.galaxy-view-switch').boundingBox())!
  expect(close.x).toBeGreaterThanOrEqual(views.x + views.width + 4)
})
