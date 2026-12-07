import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html?layout=8V&race=ksi'

test('system details move to 2D hover and route calculations keep a stable footprint', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  await page.evaluate(() => openBuilding('galaxy'))

  await expect(page.locator('.galaxy-info #system-description')).toHaveCount(0)
  const before = await page.locator('#galaxy-route-summary').boundingBox()
  await page.locator('.star-node[data-system="morn"]').hover()
  const tooltip = page.locator('#galaxy-system-tooltip')
  await expect(tooltip).toBeVisible()
  await expect(tooltip).toContainText('Морн')
  await expect(tooltip).toContainText('M3V')
  await expect(tooltip).toContainText('Планеты')
  await expect(tooltip).not.toContainText('Главная раса')
  await expect(tooltip.locator('.galaxy-planet-race')).toHaveCount(3)
  await expect(tooltip.locator('.galaxy-planet-relation')).toHaveCount(3)
  await expect(tooltip.locator('.galaxy-relation-scale')).toHaveCount(3)
  await expect(tooltip.locator('.galaxy-relation-pip')).toHaveCount(15)
  await page.screenshot({ path: 'test-results/visual/b8-galaxy-tooltip.png', fullPage: true, animations: 'disabled' })
  expect(await tooltip.evaluate(element => getComputedStyle(element).position)).toBe('fixed')
  expect(await tooltip.evaluate(element => element.parentElement === document.body)).toBe(true)
  expect((await tooltip.boundingBox())?.width).toBeLessThanOrEqual(260)

  await page.locator('.star-node[data-system="morn"]').click()
  await page.locator('#galaxy-route').click()
  await expect(page.locator('#galaxy-route-summary')).toHaveAttribute('data-ready', 'true')
  await expect(page.locator('#galaxy-route-total')).toContainText('переход')
  const after = await page.locator('#galaxy-route-summary').boundingBox()
  expect(after?.height).toBe(before?.height)
  expect(after?.y).toBe(before?.y)
})

test('3D hover shows system details without starting a camera drag', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  await page.evaluate(() => {
    openBuilding('galaxy')
    toggleGalaxyView('3d')
  })
  const point = await page.evaluate(() => galaxyHitPoints.find((candidate) => candidate.id === 'vega'))
  const box = await page.locator('#galaxy-canvas').boundingBox()
  const canvas = await page.locator('#galaxy-canvas').evaluate((element) => ({
    width: (element as HTMLCanvasElement).width,
    height: (element as HTMLCanvasElement).height,
  }))
  if (!point || !box) throw new Error('3D projection has no Vega node')
  await page.mouse.move(box.x + point.x * box.width / canvas.width, box.y + point.y * box.height / canvas.height)
  await expect(page.locator('#galaxy-system-tooltip')).toBeVisible()
  await expect(page.locator('#galaxy-system-tooltip')).toContainText('Вега')
  expect(await page.evaluate(() => galaxyDrag.active)).toBe(false)
})

test('long route calculations collapse intermediate segments', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => openBuilding('galaxy'))
  const html = await page.evaluate(() => galaxyRouteSegmentsHtml(Array.from({ length: 7 }, (_, index) => ({
    from: index % 2 ? 'vega' : 'sol',
    to: index % 2 ? 'sol' : 'vega',
    fuel: 8,
    jumps: 1,
  }))))
  await page.locator('#galaxy-route-segments').evaluate((element, markup) => { element.innerHTML = markup }, html)
  await expect(page.locator('#galaxy-route-segments > .galaxy-route-segment')).toHaveCount(3)
  await expect(page.locator('#galaxy-route-segments details summary')).toContainText('ещё 4')
  await page.locator('#galaxy-route-segments details summary').click()
  await expect(page.locator('#galaxy-route-segments details .galaxy-route-segment')).toHaveCount(4)
})
