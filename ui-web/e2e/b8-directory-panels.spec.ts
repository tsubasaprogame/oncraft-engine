import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('residents use a compact centered directory panel', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('residents'))
  const panel = (await page.locator('#popover').boundingBox())!
  expect(panel.width).toBeLessThanOrEqual(960)
  expect(panel.height).toBeLessThanOrEqual(500)
  await expect(page.locator('.resident-card')).toHaveCount(18)
  await page.screenshot({ path: 'test-results/visual/b8-residents-compact.png', animations: 'disabled' })
})

test('spaceport keeps own ship service left and pages six undistorted ship cards', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('spaceport'))
  await expect(page.locator('.port-card')).toHaveCount(6)
  const service = (await page.locator('.port-service-sidebar').boundingBox())!
  const directory = (await page.locator('.spaceport-directory').boundingBox())!
  expect(service.x).toBeLessThan(directory.x)
  const canvas = (await page.locator('.port-ship-canvas').first().boundingBox())!
  expect(canvas.width / canvas.height).toBeCloseTo(240 / 130, 1)
  const overflow = await page.locator('.port-grid-scroll').evaluate(element => ({
    overflowY: getComputedStyle(element).overflowY,
    scrollable: element.scrollHeight > element.clientHeight,
  }))
  expect(overflow.overflowY).not.toBe('auto')
  expect(overflow.scrollable).toBe(false)
  const pager = page.locator('[data-directory-page="spaceport"]')
  await expect(pager).toHaveCount(6)
  await page.locator('[data-port-page="2"]').click()
  await expect(page.locator('.port-card').first()).toHaveAttribute('data-port-ship', 'korsar')
  await expect(page.locator('.port-card')).toHaveCount(6)
  await page.screenshot({ path: 'test-results/visual/b8-spaceport-six-list.png', animations: 'disabled' })
})
