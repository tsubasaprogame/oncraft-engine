import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function openEditorSettings(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
}

async function enableEditor(page: Page) {
  await openEditorSettings(page)
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
}

async function bindBuilding(page: Page, id: string, x: number, y: number) {
  await page.locator(`.city-dock [data-building="${id}"]`).click({ button: 'right' })
  await page.locator('#city-scene').click({ button: 'right', position: { x, y } })
}

async function dragNpc(page: Page, id: string, dx: number, dy: number) {
  const hotspot = page.locator(`[data-social-npc="${id}"]`)
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + dx, box.y + box.height / 2 + dy, { steps: 5 })
  await page.mouse.up({ button: 'right' })
}

test('settings enable and disable a session editor without changing view mode', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('#editor-mode-bar')).toBeHidden()
  await openEditorSettings(page)
  await expect(page.locator('[data-settings-tab]')).toHaveCount(4)
  const before = await page.evaluate(() => (window as any).eval('viewMode'))
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#popover')).toBeHidden()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
  expect(await page.evaluate(() => (window as any).eval('viewMode'))).toBe(before)

  await openEditorSettings(page)
  await expect(page.locator('[data-editor-toggle]')).toHaveText('Выключить режим редактора')
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeHidden()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'settings')
})

test('editor bar stays inside desktop and mobile viewports', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await enableEditor(page)
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
    const bar = (await page.locator('#editor-mode-bar').boundingBox())!
    expect(bar.x).toBeGreaterThanOrEqual(0)
    expect(bar.x + bar.width).toBeLessThanOrEqual(viewport.width)
    await page.screenshot({ path: `test-results/visual/b8-editor-${viewport.width}.png`, fullPage: true, animations: 'disabled' })
    await page.getByRole('button', { name: 'Завершить', exact: true }).click()
    await expect(page.locator('#editor-mode-bar')).toBeHidden()
  }
})

test('ordinary mode never writes city or NPC placement overrides', async ({ page }) => {
  await page.goto(prototype)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()

  await page.locator('[data-building="bar"]').click()
  const hotspot = page.locator('[data-social-npc="tirk"]')
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + 40, box.y + box.height / 2 + 20, { steps: 5 })
  await page.mouse.up({ button: 'right' })
  expect(await page.evaluate(() => localStorage.getItem('b8:bar-npc-overrides:v1'))).toBeNull()
})

test('leaving editor cancels an unfinished city binding', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  const market = page.locator('.city-dock [data-building="market"]')
  await market.click({ button: 'right' })
  await expect(market).toHaveAttribute('data-binding', 'true')
  await page.getByRole('button', { name: 'Завершить', exact: true }).click()
  await expect(market).not.toHaveAttribute('data-binding', 'true')
  await page.locator('#city-scene').click({ button: 'right', position: { x: 300, y: 180 } })
  expect(await page.evaluate(() => localStorage.getItem('b8:city-building-anchors:human:v1'))).toBeNull()
})

test('city reset restores one building and preserves other anchors', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  const hotspot = page.locator('.city-hotspot[data-hotspot="market"]')
  const original = await hotspot.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, transform: (element as HTMLElement).style.transform }))
  await bindBuilding(page, 'market', 300, 180)
  await bindBuilding(page, 'residents', 520, 240)
  await page.locator('.city-dock [data-building="market"]').click({ button: 'right' })
  await expect(page.locator('#editor-reset-building')).toBeVisible()
  await page.locator('#editor-reset-building').click()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:city-building-anchors:human:v1') || '{}'))
  expect(saved.market).toBeUndefined()
  expect(saved.residents).toBeDefined()
  expect(await hotspot.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, transform: (element as HTMLElement).style.transform }))).toEqual(original)
})

test('bar reset restores the selected NPC and preserves other positions', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="bar"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="tirk"]')
  const original = await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top }))
  await dragNpc(page, 'tirk', 40, 20)
  await dragNpc(page, 'dors', 25, 15)
  await page.locator('[data-social-npc="tirk"]').click()
  await expect(page.locator('#editor-reset-npc')).toBeVisible()
  await page.locator('#editor-reset-npc').click()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:bar-npc-overrides:v1') || '{}'))
  expect(saved.tirk).toBeUndefined()
  expect(saved.dors).toBeDefined()
  expect(await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top }))).toEqual(original)
})

test('government reset preserves actor placement pose and mirroring', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0.999999 })
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="archive"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')
  const original = await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, placement: (element as HTMLElement).dataset.placement, pose: (element as HTMLElement).dataset.pose, mirrored: (element as HTMLElement).dataset.mirrored }))
  await dragNpc(page, 'iria-veres', 60, 30)
  await page.locator('[data-social-npc="iria-veres"]').click()
  await page.locator('#editor-reset-npc').click()
  expect(await sprite.evaluate(element => ({ left: (element as HTMLElement).style.left, top: (element as HTMLElement).style.top, placement: (element as HTMLElement).dataset.placement, pose: (element as HTMLElement).dataset.pose, mirrored: (element as HTMLElement).dataset.mirrored }))).toEqual(original)
})

test('Ksi city reset restores the owner-approved race anchor', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=ksi`)
  await enableEditor(page)
  await bindBuilding(page, 'market', 300, 180)
  const hotspot = page.locator('.city-hotspot[data-hotspot="market"]')
  await page.locator('.city-dock [data-building="market"]').click({ button: 'right' })
  await page.locator('#editor-reset-building').click()
  await expect(hotspot).toHaveAttribute('data-custom-anchor', 'true')
  expect(Number(await hotspot.getAttribute('data-anchor-x'))).toBeCloseTo(0.20402449660413846, 10)
  expect(Number(await hotspot.getAttribute('data-anchor-y'))).toBeCloseTo(0.7261864591750768, 10)
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:city-building-anchors:ksi:v1') || '{}'))
  expect(saved.market).toBeUndefined()
})
