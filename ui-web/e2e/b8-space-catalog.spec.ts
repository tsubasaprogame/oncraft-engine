import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('catalog keeps existing course, scan, weapons and landing behavior', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('[data-space-target]')).toHaveCount(3)
  await page.locator('[data-space-target="meridian"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
  await page.locator('[data-utility="scanner"]').click()
  await expect(page.locator('#toast')).toContainText('трюм 46 / 80')
  await page.locator('[data-utility="weapons"]').click()
  await page.locator('[data-weapon="nose"]').click()
  await page.locator('[data-space-target="warden"]').click()
  await expect(page.locator('#target-weapons-warden')).toHaveText('1')
  await page.locator('#turn-action').click()
  await expect(page.locator('#toast')).toContainText('ИЛ → Страж-7')
  await page.evaluate(() => (window as any).eval('landOnEarth()'))
  await expect(page.locator('#city-scene')).toBeVisible()
})

test('a trader can be added and moved only through the content catalog', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  const result = await page.evaluate(() => {
    const objects = structuredClone((window as any).B8UI.get().config.content.spaceObjects)
    objects.push({ id: 'meridian-2', type: 'trader', labelKey: 'space.meridian', kindKey: 'space.meridianKind', distanceKm: 9000, position: { x: 470, y: 310 }, action: 'select-space-target', hull: 64, maxHull: 80 })
    ;(window as any).B8UI.apply({ content: { spaceObjects: objects } })
    return { mode: (window as any).eval('viewMode'), selected: (window as any).eval('selectedSpaceTarget') }
  })
  expect(result).toEqual({ mode: 'space', selected: 'meridian' })
  await expect(page.locator('[data-space-target]')).toHaveCount(4)
  await expect(page.locator('[data-space-target="meridian-2"]')).toHaveAttribute('transform', 'translate(470 310)')
  await page.locator('[data-space-target="meridian-2"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
})
