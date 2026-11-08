import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function editor(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
}

async function center(page: Page, selector: string) {
  const box = (await page.locator(selector).boundingBox())!
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 }
}

test('free placement persists, normal click works and reset restores the dock', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="search"]'), frame = (await page.locator('.frame').boundingBox())!
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.46, frame.y + frame.height * 0.38, { steps: 8 })
  await page.mouse.up()
  const search = page.locator('[data-utility="search"]')
  await expect(search).toHaveClass(/hud-free-icon/)
  await expect(page.locator('#popover')).toBeHidden()
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeTruthy()
  await page.reload()
  await expect(search).toHaveClass(/hud-free-icon/)
  await search.click()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'search')
  await page.locator('#popover .close').click()
  await editor(page)
  await search.click()
  await page.locator('#editor-reset-utility').click()
  await expect(search).not.toHaveClass(/hud-free-icon/)
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeUndefined()
})

test('dock drop shifts siblings and free icon can return without firing its action', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="news"]'), to = await center(page, '[data-utility="pilots"]')
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(to.x + 8, to.y, { steps: 8 })
  await page.mouse.up()
  const order = await page.locator('.utilities [data-utility]').evaluateAll(nodes => nodes.map(node => node.getAttribute('data-utility')))
  expect(order.indexOf('news')).toBeGreaterThan(order.indexOf('ship'))
  expect(order.indexOf('news')).toBeLessThanOrEqual(order.indexOf('pilots'))
  await expect(page.locator('#popover')).toBeHidden()
  expect(new Set(order).size).toBe(order.length)
})
