import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('three existing dock groups have non-interactive material frames', async ({ page }) => {
  await page.goto(prototype)
  const modules = page.locator('.city-bottom > [data-hud-module]')
  await expect(modules).toHaveCount(3)
  await expect(modules.nth(0)).toHaveAttribute('data-hud-module', 'navigation')
  await expect(modules.nth(1)).toHaveAttribute('data-hud-module', 'context')
  await expect(modules.nth(2)).toHaveAttribute('data-hud-module', 'commands')
  for (let index = 0; index < 3; index += 1) {
    const module = modules.nth(index)
    await expect(module).toHaveCSS('position', 'relative')
    expect(await module.evaluate(el => getComputedStyle(el, '::before').pointerEvents)).toBe('none')
    expect(await module.evaluate(el => getComputedStyle(el).boxShadow)).not.toBe('none')
  }
  await expect(page.locator('#turn-action')).toBeVisible()
  await expect(page.locator('#context-action')).toBeVisible()
})

test('popover uses the shared material surface in city and space palettes', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'morn', planet: 'ksi' })))
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('news'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await expect(page.locator('#popover')).toHaveCSS('position', 'absolute')
  expect(await page.locator('#popover').evaluate(el => getComputedStyle(el).backgroundImage)).toContain('linear-gradient')
  await page.evaluate(() => { (window as any).closeBuilding(); (window as any).enterSpace(); (window as any).openBuilding('news') })
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  await expect(page.locator('#popover')).toBeVisible()
})
