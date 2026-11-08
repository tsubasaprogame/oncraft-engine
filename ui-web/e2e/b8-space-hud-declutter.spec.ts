import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enterSpace(page: Page) {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('#space-scene')).toBeVisible()
}

async function visibleBox(page: Page, selector: string) {
  const locator = page.locator(selector)
  await expect(locator).toBeVisible()
  return (await locator.boundingBox())!
}

test('turn action stays right and space noise is hidden on both scenes', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1024, height: 768 }, { width: 800, height: 700 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await enterSpace(page)
    for (const scene of ['space', 'city']) {
      if (scene === 'city') await page.evaluate(() => (window as any).eval('landOnEarth()'))
      await expect(page.locator('#context-action')).toBeVisible()
      await expect(page.locator('#context-action')).toHaveText(scene === 'space' ? 'К Земле ↓' : 'На орбиту ↑')
      await expect(page.locator('.space-mode')).toBeHidden()
      await expect(page.locator('.space-hint')).toBeHidden()
      const bottom = await visibleBox(page, '.city-bottom')
      const turn = await visibleBox(page, '#turn-action')
      expect(turn.x + turn.width).toBeGreaterThan(bottom.x + bottom.width - 70)
      expect(await page.locator('.city-bottom').evaluate(el => getComputedStyle(el).display)).toBe('flex')
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    }
    if (viewport.width === 1440) {
      await page.evaluate(() => (window as any).eval('enterSpace()'))
      await page.screenshot({ path: 'test-results/visual/b8-space-hud-right-turn.png', fullPage: true, animations: 'disabled' })
    }
  }
})

test('context action moves between orbit and Earth from the game HUD', async ({ page }) => {
  await page.goto(prototype)
  const contextAction = page.locator('#context-action')
  await expect(contextAction).toBeVisible()
  await expect(contextAction).toHaveText('На орбиту ↑')
  await contextAction.click()
  await expect(page.locator('#space-scene')).toBeVisible()
  await expect(page.locator('#city-scene')).toBeHidden()
  await expect(contextAction).toHaveText('К Земле ↓')
  await contextAction.click()
  await expect(page.locator('#city-scene')).toBeVisible()
  await expect(page.locator('#space-scene')).toBeHidden()
  await expect(contextAction).toHaveText('На орбиту ↑')
})

test('scanner tooltip is visible and unclipped above the dock', async ({ page }) => {
  for (const width of [1440, 1024, 800]) {
    await page.setViewportSize({ width, height: 900 })
    await enterSpace(page)
    const scanner = page.locator('[data-utility="scanner"]')
    await scanner.hover()
    await expect(scanner).toHaveCSS('overflow', 'visible')
    await expect.poll(() => scanner.evaluate(el => getComputedStyle(el, '::after').opacity)).toBe('1')
    const geometry = await scanner.evaluate(el => {
      const rect = el.getBoundingClientRect(), frame = document.querySelector('.frame')!.getBoundingClientRect()
      const style = getComputedStyle(el, '::after'), bottom = document.querySelector('.city-bottom')!
      const height = parseFloat(style.height) + parseFloat(style.paddingTop) + parseFloat(style.paddingBottom) + parseFloat(style.borderTopWidth) + parseFloat(style.borderBottomWidth)
      return { frameTop: frame.top, tooltipTop: rect.top - 8 - height, dockOverflow: getComputedStyle(bottom).overflowX }
    })
    expect(geometry.tooltipTop).toBeGreaterThanOrEqual(geometry.frameTop)
    expect(geometry.dockOverflow).toBe('visible')
  }
  await page.setViewportSize({ width: 390, height: 844 })
  const utilities = page.locator('.city-bottom .utilities')
  expect(await utilities.evaluate(el => getComputedStyle(el).overflowX)).toBe('auto')
  expect(await page.locator('[data-utility="scanner"]').evaluate(el => getComputedStyle(el, '::after').display)).toBe('none')
})
