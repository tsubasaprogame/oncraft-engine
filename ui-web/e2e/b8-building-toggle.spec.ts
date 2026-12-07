import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enableEditor(page: import('@playwright/test').Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
}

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
  await expect(path).toHaveAttribute('d', pinnedPath!)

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

test('right-clicking a Ksi dock building and the panorama persists a custom connector anchor', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await enableEditor(page)

  const marketButton = page.locator('.city-dock [data-building="market"]')
  const scene = page.locator('#city-scene')
  const marketHotspot = page.locator('.city-hotspot[data-hotspot="market"]')
  await marketButton.click({ button: 'right' })
  await expect(marketButton).toHaveAttribute('data-binding', 'true')

  const bounds = await scene.boundingBox()
  if (!bounds) throw new Error('City scene has no bounds')
  await scene.click({ button: 'right', position: { x: bounds.width * 0.31, y: bounds.height * 0.27 } })

  await expect(marketHotspot).toHaveAttribute('data-custom-anchor', 'true')
  await expect(marketButton).not.toHaveAttribute('data-binding', 'true')
  await expect.poll(() => page.evaluate(() => localStorage.getItem('b8:city-building-anchors:ksi:v1'))).not.toBeNull()

  await marketButton.hover()
  await expect(page.locator('#city-connector-target')).toHaveAttribute('transform', /translate\(/)
  const pinnedTarget = await page.locator('#city-connector-target').getAttribute('transform')

  await page.reload()
  await expect(marketHotspot).toHaveAttribute('data-custom-anchor', 'true')
  await marketButton.hover()
  await expect(page.locator('#city-connector-target')).toHaveAttribute('transform', pinnedTarget!)
})

test('residents support the same persisted right-click panorama binding as other buildings', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)
  await enableEditor(page)

  const residentsButton = page.locator('.city-dock [data-building="residents"]')
  const residentsHotspot = page.locator('.city-hotspot[data-hotspot="residents"]')
  await expect(residentsHotspot).toBeVisible()
  await residentsButton.click({ button: 'right' })
  await expect(residentsButton).toHaveAttribute('data-binding', 'true')

  const scene = page.locator('#city-scene')
  const bounds = await scene.boundingBox()
  if (!bounds) throw new Error('City scene has no bounds')
  await scene.click({ button: 'right', position: { x: bounds.width * 0.57, y: bounds.height * 0.44 } })

  await expect(residentsHotspot).toHaveAttribute('data-custom-anchor', 'true')
  await expect(residentsButton).not.toHaveAttribute('data-binding', 'true')
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:city-building-anchors:human:v1') || '{}'))
  expect(saved.residents).toBeDefined()

  await residentsButton.hover()
  const pinnedTarget = await page.locator('#city-connector-target').getAttribute('transform')
  await page.reload()
  await expect(residentsHotspot).toHaveAttribute('data-custom-anchor', 'true')
  await residentsButton.hover()
  await expect(page.locator('#city-connector-target')).toHaveAttribute('transform', pinnedTarget!)
})

test('a manually bound building keeps its full panorama hitbox', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)
  await enableEditor(page)

  const marketButton = page.locator('.city-dock [data-building="market"]')
  const marketHotspot = page.locator('.city-hotspot[data-hotspot="market"]')
  const original = await marketHotspot.boundingBox()
  if (!original) throw new Error('Original market hotspot has no bounds')

  await marketButton.click({ button: 'right' })
  const scene = page.locator('#city-scene')
  const sceneBounds = await scene.boundingBox()
  if (!sceneBounds) throw new Error('City scene has no bounds')
  await scene.click({ button: 'right', position: { x: sceneBounds.width * 0.31, y: sceneBounds.height * 0.27 } })

  const bound = await marketHotspot.boundingBox()
  if (!bound) throw new Error('Bound market hotspot has no bounds')
  expect(bound.width).toBeGreaterThanOrEqual(original.width)
  expect(bound.height).toBeGreaterThanOrEqual(original.height)

  await page.mouse.click(bound.x + bound.width * 0.1, bound.y + bound.height * 0.5)
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')

  await page.reload()
  const restored = await marketHotspot.boundingBox()
  expect(restored?.width).toBeGreaterThanOrEqual(original.width)
  expect(restored?.height).toBeGreaterThanOrEqual(original.height)
})
