import { expect, test } from '@playwright/test'

for (const viewport of [{ width: 1440, height: 900 }, { width: 1024, height: 768 }]) {
  test(`B8 space visual acceptance ${viewport.width}x${viewport.height}`, async ({ page }) => {
    const errors: string[] = []
    page.on('pageerror', (error) => errors.push(error.message))
    page.on('console', (message) => {
      if (message.type() === 'error') errors.push(message.text())
    })
    await page.setViewportSize(viewport)
    await page.goto('/?hud=react')
    await expect(page.getByRole('group', { name: 'Объекты тактической сцены' })).toBeVisible()
    await expect(page.locator('.brand-mark')).toHaveCSS('color', 'rgb(183, 243, 107)')
    await expect(page.locator('.topbar')).toHaveCSS('height', '54px')
    await page.screenshot({
      path: `test-results/visual/space-b8-clear-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })

    const trader = page.getByRole('button', { name: 'Выбрать Мирка', exact: true })
      .and(page.locator('.space-viewport > .space-object'))
    await trader.click()
    await expect(page.locator('.space-object.selected .object-label')).toHaveCSS('border-bottom-color', 'rgb(183, 243, 107)')
    await page.keyboard.press('w')
    await expect(page.getByRole('group', { name: 'Оружие' })).toBeVisible()
    await page.screenshot({
      path: `test-results/visual/space-b8-weapons-${viewport.width}.png`,
      fullPage: true,
      animations: 'disabled',
    })

    const dimensions = await page.evaluate(() => ({
      scrollWidth: document.documentElement.scrollWidth,
      width: innerWidth,
      scrollHeight: document.documentElement.scrollHeight,
      height: innerHeight,
    }))
    expect(dimensions.scrollWidth).toBeLessThanOrEqual(dimensions.width)
    expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.height)
    expect(errors).toEqual([])
  })
}
