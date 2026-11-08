import { expect, test } from '@playwright/test'

test('root opens the canonical B8 HUD without a React shell', async ({ page }) => {
  await page.goto('/')
  await expect(page).toHaveURL(/\/prototypes\/city-command-center-v8\.html$/)
  await expect(page).toHaveTitle('OnCraft — B8 · командный центр')
  await expect(page.locator('.frame')).toBeVisible()
  await expect(page.getByTestId('game-shell')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/visual/b8-default-hud-root.png', fullPage: true, animations: 'disabled' })
})

test('root redirect preserves B8 race and layout parameters', async ({ page }) => {
  await page.goto('/?layout=8V&race=ksi')
  await expect(page).toHaveURL(/\/prototypes\/city-command-center-v8\.html\?layout=8V&race=ksi$/)
  await expect(page.locator('.frame')).toBeVisible()
})

test('explicit React demo route remains available', async ({ page }) => {
  await page.goto('/?hud=react')
  await expect(page.getByTestId('game-shell')).toBeVisible()
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-runtime', 'demo')
})
