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

test('scene depth visual matrix covers races panels and responsive layouts', async ({ page }) => {
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { frame: raceId, motion: raceId },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-space.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => { (window as any).landOnEarth(); (window as any).openBuilding('bar') })
    await page.waitForFunction(() => [...document.querySelectorAll('.social-stage img')].every(image => (image as HTMLImageElement).complete))
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-bar.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => { (window as any).closeBuilding(); (window as any).openBuilding('archive') })
    await page.waitForFunction(() => [...document.querySelectorAll('.social-stage img')].every(image => (image as HTMLImageElement).complete))
    await page.screenshot({ path: `test-results/visual/b8-depth-${race}-government.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'ksi', motion: 'kovanye' },
    paletteSettings: { space: 'morn', planet: 'morn' },
  }))
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-depth-mixed-space.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 1024, height: 768 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-depth-space-1024.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('bar'))
  await page.screenshot({ path: 'test-results/visual/b8-depth-bar-390.png', fullPage: true, animations: 'disabled' })
})
