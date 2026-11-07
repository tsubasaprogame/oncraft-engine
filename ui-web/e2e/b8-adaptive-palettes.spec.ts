import { expect, test, type Page } from '@playwright/test'

async function openSettings(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
}

async function choosePalette(page: Page, context: 'space' | 'planet', id: string) {
  await page.locator(`[data-palette-choice="${context}"][data-palette-id="${id}"]`).click()
}

test('space and planet palettes persist independently across transitions and reload', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')

  await openSettings(page)
  await choosePalette(page, 'planet', 'classic-green')
  await choosePalette(page, 'space', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.locator('#popover .close').click()

  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')

  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.locator('#context-action').click()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')

  await openSettings(page)
  await choosePalette(page, 'space', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
  await page.locator('#popover .close').click()
  await page.locator('#context-action').click()
  await openSettings(page)
  await choosePalette(page, 'planet', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
})
