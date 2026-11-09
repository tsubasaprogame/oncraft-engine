import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('Ksi city uses the unique Ksa-Mor panorama and keeps building controls working', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/b8-city-isometric.jpg')

  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png')
  await expect.poll(() => page.locator('.city-art-generated').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await expect(page.locator('.top .system strong')).toHaveText('Кса-Мор')
  await expect(page.locator('.city-dock [data-building="bar"]')).toContainText('Малое Одолжение')

  await page.locator('.building[data-building="market"]').hover()
  await expect(page.locator('.city-connector')).toBeVisible()
  await page.locator('.building[data-building="market"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')
})

test('Ksi city falls back to the previous panorama when Ksa-Mor cannot load', async ({ page }) => {
  await page.route('**/assets/procedural/planets/habitable/ksi-ksamor-v1/ksi.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=ksi`)

  await expect(page.locator('.city-art-generated')).toHaveAttribute('src', 'assets/procedural/planets/habitable/earth-capital-v1/ksi.png')
  await expect.poll(() => page.locator('.city-art-generated').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await page.locator('.building[data-building="market"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Товарный рынок')
})

test('Ksa-Mor ships with owner-approved building anchors and full hitboxes', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:ksi:v1'))).toBeNull()

  const readAnchors = () => page.locator('.city-hotspot').evaluateAll(elements => Object.fromEntries(elements.map(element => [
    element.getAttribute('data-hotspot'),
    { x: Number(element.getAttribute('data-anchor-x')), y: Number(element.getAttribute('data-anchor-y')) }
  ])))
  const anchors = await readAnchors()
  expect(anchors).toEqual({
    spaceport: { x: 0.17016622888760305, y: 0.2581622297179803 },
    equipment: { x: 0.1709536304624062, y: 0.4626388348205953 },
    market: { x: 0.20402449660413846, y: 0.7261864591750768 },
    bar: { x: 0.61189851235217, y: 0.47627060849410296 },
    archive: { x: 0.8536307958167368, y: 0.5959272885171147 },
    residents: { x: 0.8095363076277605, y: 0.283911135545717 }
  })

  const sizes = await page.locator('.city-hotspot').evaluateAll(elements => elements.map(element => ({
    width: element.getBoundingClientRect().width,
    height: element.getBoundingClientRect().height
  })))
  for (const size of sizes) {
    expect(size.width).toBeGreaterThan(46)
    expect(size.height).toBeGreaterThan(46)
  }

  await page.reload()
  expect(await readAnchors()).toEqual(anchors)
})

test('Ksi venues use separate interiors and actors while dialogue actions remain available', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/ksamor-small-favor-v1.png')
  await expect(page.locator('.social-scene[data-scene="bar"]')).toHaveAttribute('data-scene-id', 'ksi-small-favor-v1')
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/ksamor-small-favor-counter-front-v1.png')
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

test('Ksi small-favor bar falls back to the previous layered interior', async ({ page }) => {
  await page.route('**/assets/procedural/venues/ksi/bar/ksamor-small-favor-*.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-scene[data-scene="bar"]')).toHaveAttribute('data-scene-id', 'ksi-small-favor-v1')
  await expect(page.locator('.social-art')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/earth-capital-v1.png')
  await expect.poll(() => page.locator('.social-art').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveAttribute('src', 'assets/procedural/venues/ksi/bar/counter-front.png')
  await expect.poll(() => page.locator('[data-layer-id="bar-counter-front"]').evaluate(image => (image as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
  await page.locator('[data-social-action="accept-work"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сопровождение до Веги')
})

test('Ksi bar keeps NPC anchors fixed during dialogue and remains usable on mobile', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await page.locator('[data-building="bar"]').click()
  const positions = () => page.locator('.social-npc-sprite').evaluateAll(images => images.map(image => ({
    id: image.getAttribute('data-npc-id'), left: (image as HTMLElement).style.left, top: (image as HTMLElement).style.top,
  })))
  const initial = await positions()
  for (const id of ['tirk', 'dors', 'barkeeper']) {
    await page.locator(`[data-social-npc="${id}"]`).click()
    expect(await positions()).toEqual(initial)
  }
  await page.setViewportSize({ width: 390, height: 844 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.locator('[data-social-npc="barkeeper"]').click()
  await expect(page.locator('.social-speaker')).toHaveText('Шшеин')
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
