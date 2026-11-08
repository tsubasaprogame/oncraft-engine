import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function openEditorSettings(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
}

async function enableEditor(page: Page) {
  await openEditorSettings(page)
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
}

test('settings enable and disable a session editor without changing view mode', async ({ page }) => {
  await page.goto(prototype)
  await openEditorSettings(page)
  await expect(page.locator('[data-settings-tab]')).toHaveCount(4)
  const before = await page.evaluate(() => (window as any).eval('viewMode'))
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#popover')).toBeHidden()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
  expect(await page.evaluate(() => (window as any).eval('viewMode'))).toBe(before)

  await openEditorSettings(page)
  await expect(page.locator('[data-editor-toggle]')).toHaveText('Выключить режим редактора')
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeHidden()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'settings')
})

test('editor bar stays inside desktop and mobile viewports', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await enableEditor(page)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    const bar = (await page.locator('#editor-mode-bar').boundingBox())!
    expect(bar.x).toBeGreaterThanOrEqual(0)
    expect(bar.x + bar.width).toBeLessThanOrEqual(viewport.width)
    await page.screenshot({ path: `test-results/visual/b8-editor-${viewport.width}.png`, fullPage: true, animations: 'disabled' })
    await page.getByRole('button', { name: 'Завершить', exact: true }).click()
    await expect(page.locator('#editor-mode-bar')).toBeHidden()
  }
})

test('ordinary mode never writes city or NPC placement overrides', async ({ page }) => {
  await page.goto(prototype)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()

  await page.locator('[data-building="bar"]').click()
  const hotspot = page.locator('[data-social-npc="tirk"]')
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + 40, box.y + box.height / 2 + 20, { steps: 5 })
  await page.mouse.up({ button: 'right' })
  expect(await page.evaluate(() => localStorage.getItem('b8:bar-npc-overrides:v1'))).toBeNull()
})

test('leaving editor cancels an unfinished city binding', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).toHaveAttribute('data-binding', 'true')
  await page.getByRole('button', { name: 'Завершить', exact: true }).click()
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()
})
