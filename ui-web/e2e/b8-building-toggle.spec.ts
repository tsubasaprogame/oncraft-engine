import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('clicking the active dock building closes its panel without breaking internal updates', async ({ page }) => {
  await page.goto(prototype)

  const marketButton = page.locator('.city-dock [data-building="market"]')
  await marketButton.click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')

  await page.locator('[data-market-side="buy"] [data-market-item="industrial-parts"]').click()
  await expect(page.locator('#popover')).toBeVisible()
  await expect(page.locator('[data-market-side="buy"] [data-market-item="industrial-parts"]')).toHaveClass(/selected/)

  await marketButton.click()
  await expect(page.locator('#popover')).toBeHidden()

  await marketButton.click()
  await expect(page.locator('#popover')).toBeVisible()
  await page.locator('.city-dock [data-building="bar"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Бар «Дальний причал»')
  await page.locator('.city-dock [data-building="bar"]').click()
  await expect(page.locator('#popover')).toBeHidden()
})

for (const race of ['human', 'ksi']) {
test(`${race} buildings keep their connector pinned and retract it on the second click`, async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=${race}`)

  const marketButton = page.locator('.city-dock [data-building="market"]')
  const connector = page.locator('#city-connector')
  const path = page.locator('#city-connector-path')
  await marketButton.click()
  await expect(connector).toHaveClass(/visible/)
  await expect(connector).toHaveAttribute('data-active', 'market')
  const pinnedPath = await path.getAttribute('d')

  await page.locator('.head h1').hover()
  await expect(connector).toHaveClass(/visible/)
  await expect(path).toHaveAttribute('d', pinnedPath)

  await marketButton.click()
  await expect(page.locator('#popover')).toBeHidden()
  await expect(connector).not.toHaveClass(/visible/)
  await expect(path).toHaveCSS('stroke-dashoffset', '1px')

  await page.locator('.city-dock [data-building="bar"]').click()
  await expect(connector).toHaveClass(/visible/)
  await expect(connector).toHaveAttribute('data-active', 'bar')
  await page.locator('.city-dock [data-building="archive"]').click()
  await expect(connector).toHaveClass(/visible/)
  await expect(connector).toHaveAttribute('data-active', 'archive')
})
}

test('clicking a building on the panorama pins its connector until the panel closes', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)

  await page.locator('.city-hotspot[data-hotspot="market"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')
  await expect(page.locator('#city-connector')).toHaveClass(/visible/)
  await expect(page.locator('#city-connector')).toHaveAttribute('data-active', 'market')

  await page.keyboard.press('Escape')
  await expect(page.locator('#popover')).toBeHidden()
  await expect(page.locator('#city-connector')).not.toHaveClass(/visible/)
  await expect(page.locator('#city-connector-path')).toHaveCSS('stroke-dashoffset', '1px')
})
