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
  await page.screenshot({ path: 'test-results/visual/b8-earth-city.png', fullPage: true, animations: 'disabled' })

  await openSettings(page)
  await page.screenshot({ path: 'test-results/visual/b8-palette-settings.png', fullPage: true, animations: 'disabled' })
  await choosePalette(page, 'planet', 'classic-green')
  await choosePalette(page, 'space', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.locator('#popover .close').click()

  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await page.evaluate(() => (window as any).eval('landOnEarth()'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')

  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'classic-green')
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')

  await openSettings(page)
  await choosePalette(page, 'space', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
  await page.locator('#popover .close').click()
  await page.screenshot({ path: 'test-results/visual/b8-human-space.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => (window as any).eval('landOnEarth()'))
  await openSettings(page)
  await choosePalette(page, 'planet', 'auto')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'human')
})


test('Earth government uses human House representatives and completes the existing quest', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  await page.locator('[data-building="archive"]').click()
  await expect(page.getByRole('heading', { name: 'Правительство', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Ирия Верес', exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Марк Соллен', exact: true })).toBeVisible()
  await expect(page.getByText('Кел-Ан', { exact: true })).toHaveCount(0)
  await expect(page.locator('.social-art')).toHaveJSProperty('complete', true)
  await expect(page.locator('.social-npc-sprite')).toHaveCount(2)
  await page.screenshot({ path: 'test-results/visual/b8-earth-government.png', fullPage: true, animations: 'disabled' })
  await page.getByRole('button', { name: 'Передать пакет →' }).click()
  await expect(page.getByText('Пакет данных передан · задание «Тихий канал» завершено')).toBeVisible()
  await expect(page.locator('#resource-inventory')).toHaveText('19 / 96')
  await page.locator('[data-utility="inventory"]').click()
  await expect(page.locator('[data-storage-location="ship"][data-storage-index="1"] .item-count')).toHaveText('1')
})


test('Earth bar keeps three interactive NPCs inside the panel at 1440 and 1280', async ({ page }) => {
  await page.goto('/prototypes/city-command-center-v8.html')
  for (const width of [1440, 1280]) {
    await page.setViewportSize({ width, height: 900 })
    await page.locator('[data-building="bar"]').click()
    await expect(page.locator('.social-npc-sprite')).toHaveCount(3)
    for (const name of ['Тирк', 'Barkeeper', 'Клерк Дорс']) {
      await page.getByRole('button', { name, exact: true }).click()
      await expect(page.locator('.social-speaker')).toHaveText(name)
    }
    const panel = await page.locator('#popover').boundingBox()
    const actions = await page.locator('.social-actions').boundingBox()
    expect(panel).not.toBeNull()
    expect(actions).not.toBeNull()
    expect(actions!.y + actions!.height).toBeLessThanOrEqual(panel!.y + panel!.height)
    await page.screenshot({ path: `test-results/visual/b8-earth-bar-${width}.png`, fullPage: true, animations: 'disabled' })
    await page.locator('#popover .close').click()
  }
})
