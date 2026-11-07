import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const buildings = [
  ['spaceport', 'Космопорт «Восток»'],
  ['equipment', 'Оборудование'],
  ['market', 'Товарный рынок'],
  ['bar', 'Бар «Дальний причал»'],
  ['archive', 'Правительство'],
  ['residents', 'Жители планеты'],
] as const

test('building panels omit header bands and center above the dock', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)

  for (const [id, title] of buildings) {
    await page.locator(`.city-dock [data-building="${id}"]`).click()
    await expect(page.locator('#popover')).toBeVisible()
    await expect(page.locator('#popover .pop-head')).toHaveCount(0)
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

    await page.locator('#popover > .close').click()
    await expect(page.locator('#popover')).toBeHidden()
    await expect(page.locator('#system-place')).toBeHidden()
  }
})
