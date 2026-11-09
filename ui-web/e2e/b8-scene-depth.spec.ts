import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('space depth is decorative and existing targets remain usable', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).enterSpace())
  await expect(page.locator('.space-depth-haze')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.planet-atmosphere')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.planet-clouds')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.player-flight-ship')).toHaveAttribute('filter', 'url(#flight-depth)')
  await page.locator('[data-space-target="meridian"]').click()
  await expect(page.locator('#space-autopilot')).toHaveText('Курс → «Меридиан»')
  await page.locator('[data-utility="weapons"]').click()
  await page.locator('[data-weapon="nose"]').click()
  await page.locator('[data-space-target="warden"]').click()
  await expect(page.locator('#target-weapons-warden')).toHaveText('1')
})

test('social grading stays below hotspots and preserves dialogue actions', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-npc-sprite').first()).toHaveCSS('filter', /drop-shadow/)
  const decoration = await page.locator('.social-stage').evaluate(element => ({
    events: getComputedStyle(element, '::after').pointerEvents,
    z: getComputedStyle(element, '::after').zIndex,
  }))
  expect(decoration.events).toBe('none')
  expect(Number(decoration.z)).toBeLessThan(60)
  await page.locator('[data-social-action="hear-vega"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сигнал над Вегой')
  await expect(page.locator('.social-hotspot').first()).toHaveCSS('z-index', '60')
})

test('city atmosphere does not intercept building controls', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.city-shade')).toHaveCSS('pointer-events', 'none')
  await expect(page.locator('.city-shade')).toHaveCSS('background-image', /radial-gradient/)
  await page.locator('[data-building="equipment"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('.equipment-grid')).toBeVisible()
})
