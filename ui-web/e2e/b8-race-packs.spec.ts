import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('Ksi city art preserves the shared building hotspot geometry', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/b8-city-isometric.jpg')
  const humanHotspots = await page.locator('.city-hotspot').evaluateAll(elements => elements.map(element => {
    const rect = element.getBoundingClientRect()
    return { id: element.getAttribute('data-hotspot'), x: rect.x, y: rect.y, width: rect.width, height: rect.height }
  }))

  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/procedural/planets/habitable/earth-capital-v1/ksi.png')
  const ksiHotspots = await page.locator('.city-hotspot').evaluateAll(elements => elements.map(element => {
    const rect = element.getBoundingClientRect()
    return { id: element.getAttribute('data-hotspot'), x: rect.x, y: rect.y, width: rect.width, height: rect.height }
  }))
  expect(ksiHotspots).toEqual(humanHotspots)

  await page.locator('.building[data-building="market"]').hover()
  await expect(page.locator('.city-connector')).toBeVisible()
})

test('Ksi venues use separate interiors and actors while dialogue actions remain available', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/earth-capital-v1.png')
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/counter-front.png')
  await expect(page.locator('.social-npc-sprite[data-npc-id="barkeeper"]')).toHaveAttribute('src', /shshein\.png$/)
  await expect(page.locator('.social-speaker')).toHaveText('Шшеин')
  await page.locator('[data-social-action="accept-work"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сопровождение до Веги')

  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Долговая книга')
  await expect(page.locator('.city-dock [data-building="archive"]')).toContainText('Долговая книга')
  await expect(page.locator('.city-dock [data-building="archive"] small')).toHaveText('долг и обязательства')
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/government/earth-capital-v1.png')
  await expect(page.locator('[data-layer-id="government-table-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/government/table-front.png')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk-ledger"]')).toBeVisible()
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveCount(0)
  await page.locator('[data-social-action="ledger-terms"]').click()
  await expect(page.locator('.social-quote')).toContainText('Долг будет записан честно')
})

test('Ksi planet palette follows race unless the player fixed a palette', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')

  await page.addInitScript(() => {
    localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'auto', planet: 'morn' }))
  })
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
})

test('dialogue cards follow the active palette instead of staying blue', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="archive"]').click()
  const ksiBackground = await page.locator('.social-dialogue-card').first().evaluate(element => getComputedStyle(element).backgroundImage)

  await page.addInitScript(() => {
    localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'auto', planet: 'morn' }))
  })
  await page.reload()
  await page.locator('[data-building="archive"]').click()
  const mornBackground = await page.locator('.social-dialogue-card').first().evaluate(element => getComputedStyle(element).backgroundImage)

  expect(mornBackground).not.toBe(ksiBackground)
})

test('an unknown race falls back to the complete human pack', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=unknown`)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/b8-city-isometric.jpg')
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/human/bar/earth-capital-v1.png')
  await expect(page.locator('.social-speaker')).toHaveText('Barkeeper')
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toBeVisible()
})
