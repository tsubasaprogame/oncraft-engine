import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enterSpace(page: Page) {
  await page.goto(prototype)
  await page.locator('#context-action').click()
  await expect(page.locator('#space-scene')).toBeVisible()
}

async function visibleBox(page: Page, selector: string) {
  const locator = page.locator(selector)
  await expect(locator).toBeVisible()
  return (await locator.boundingBox())!
}

test('space controls stay left while essential information stays right', async ({ page }) => {
  for (const viewport of [
    { width: 1440, height: 900 },
    { width: 1024, height: 768 },
    { width: 800, height: 700 },
    { width: 390, height: 844 },
  ]) {
    await page.setViewportSize(viewport)
    await enterSpace(page)

    await expect(page.locator('.space-bearing')).toBeHidden()
    const bottom = page.locator('.city-bottom')
    await expect(bottom).toHaveCSS('display', 'flex')

    const frame = await visibleBox(page, '.frame')
    const menu = await visibleBox(page, '.location-status')
    const navigation = await visibleBox(page, '.city-bottom .utilities')
    const actions = await visibleBox(page, '.flight-actions')
    expect(menu.x).toBeGreaterThanOrEqual(frame.x)
    expect(navigation.x).toBeGreaterThanOrEqual(menu.x + menu.width)
    expect(actions.x).toBeGreaterThanOrEqual(navigation.x + navigation.width)

    const vitals = await visibleBox(page, '.space-vitals')
    expect(vitals.x).toBeGreaterThanOrEqual(frame.x)
    expect(vitals.x + vitals.width).toBeLessThanOrEqual(frame.x + frame.width)

    if (viewport.width > 650) {
      expect(vitals.x).toBeGreaterThan(frame.x + frame.width / 2)
      const mode = await visibleBox(page, '.space-mode')
      expect(mode.x).toBeGreaterThan(frame.x + frame.width / 2)
      if (viewport.width > 900) {
        const hint = await visibleBox(page, '.space-hint')
        expect(mode.y + mode.height).toBeLessThanOrEqual(hint.y + 1)
      } else {
        await expect(page.locator('.space-hint')).toBeHidden()
      }
    } else {
      await expect(page.locator('.space-mode')).toBeHidden()
      await expect(page.locator('.space-hint')).toBeHidden()
    }

    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)

    await page.locator('[data-space-target="meridian"]').focus()
    const target = await visibleBox(page, '#space-hover-card')
    expect(target.x).toBeGreaterThanOrEqual(frame.x)
    expect(target.x + target.width).toBeLessThanOrEqual(frame.x + frame.width)
    if (viewport.width > 650) {
      expect(target.x).toBeGreaterThan(frame.x + frame.width / 2)
      expect(target.y).toBeGreaterThanOrEqual(vitals.y + vitals.height - 1)
    }

    if (viewport.width === 1440) {
      await page.locator('[data-utility="weapons"]').click()
      await expect(page.locator('#weapon-tray')).toHaveClass(/open/)
      await page.locator('[data-space-target="meridian"]').hover()
      await page.screenshot({ path: 'test-results/visual/b8-space-declutter-desktop.png', fullPage: true, animations: 'disabled' })
      await page.locator('[data-utility="weapons"]').click()
    }
    if (viewport.width === 390) {
      await page.screenshot({ path: 'test-results/visual/b8-space-declutter-mobile.png', fullPage: true, animations: 'disabled' })
    }

    await page.locator('#context-action').scrollIntoViewIfNeeded()
    await page.locator('#context-action').click()
    await expect(page.locator('#city-scene')).toBeVisible()
    await expect(bottom).toHaveCSS('display', 'grid')
  }
})
