import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enableEditor(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('#editor-mode-bar')).toBeVisible()
}

function snap(value: number, size: number) {
  return Math.max(20, Math.min(size - 20, Math.round((value - 20) / 40) * 40 + 20))
}

test('material dock stays below the scene instead of extending six pixels upward', async ({ page }) => {
  await page.goto(prototype)
  const geometry = await page.evaluate(() => {
    const scene = document.querySelector('.city-scene')!.getBoundingClientRect()
    const dock = document.querySelector('.city-bottom')!.getBoundingClientRect()
    return { sceneBottom: scene.bottom, dockTop: dock.top, dockHeight: dock.height }
  })
  expect(geometry.dockHeight).toBe(58)
  expect(geometry.dockTop).toBeCloseTo(geometry.sceneBottom, 0)
})

test('building binding previews a translucent ghost and commits the highlighted grid cell', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('.city-dock [data-building="market"]').click({ button: 'right' })
  const scene = page.locator('#city-scene')
  const grid = scene.locator('.editor-placement-grid')
  await expect(grid).toBeVisible()
  const bounds = (await scene.boundingBox())!
  const target = { x: bounds.width * 0.31, y: bounds.height * 0.27 }
  await page.mouse.move(bounds.x + target.x, bounds.y + target.y)
  const ghost = scene.locator('.editor-placement-ghost')
  await expect(ghost).toBeVisible()
  await expect(ghost).toHaveCSS('opacity', '0.72')
  const preview = grid.locator('.editor-placement-preview')
  const expected = { x: snap(target.x, bounds.width), y: snap(target.y, bounds.height) }
  await expect(preview).toHaveCSS('left', `${expected.x}px`)
  await expect(preview).toHaveCSS('top', `${expected.y}px`)
  await page.screenshot({ path: 'test-results/visual/b8-building-placement-grid.png', animations: 'disabled' })
  await page.mouse.click(bounds.x + target.x, bounds.y + target.y, { button: 'right' })
  await expect(grid).toBeHidden()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:city-building-anchors:human:v1') || '{}').market)
  expect(saved.x * bounds.width).toBeCloseTo(expected.x, 0)
  expect(saved.y * bounds.height).toBeCloseTo(expected.y, 0)
})

test('NPC right drag keeps a translucent ghost under the pointer and saves the previewed cell', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="bar"]').click()
  const hotspot = page.locator('[data-social-npc="tirk"]')
  const stage = page.locator('.social-stage')
  const box = (await hotspot.boundingBox())!
  const bounds = (await stage.boundingBox())!
  const initial = await hotspot.evaluate(element => ({ x: parseFloat((element as HTMLElement).style.left), y: parseFloat((element as HTMLElement).style.top) }))
  const start = { x: box.x + box.width / 2, y: box.y + box.height / 2 }
  const target = { x: start.x + 63, y: start.y + 34 }
  await page.mouse.move(start.x, start.y)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(target.x, target.y, { steps: 5 })
  const grid = stage.locator('.editor-placement-grid')
  await expect(grid).toBeVisible()
  await expect(grid).toHaveCSS('background-size', '10px 10px, 10px 10px')
  const ghost = stage.locator('.editor-placement-ghost')
  await expect(ghost).toBeVisible()
  await expect(ghost).toHaveCSS('opacity', '0.72')
  const ghostBox = (await ghost.boundingBox())!
  expect(ghostBox.x + ghostBox.width / 2).toBeCloseTo(target.x, 0)
  expect(ghostBox.y + ghostBox.height / 2).toBeCloseTo(target.y, 0)
  const preview = grid.locator('.editor-placement-preview')
  const previewBox = (await preview.boundingBox())!
  await page.screenshot({ path: 'test-results/visual/b8-npc-placement-grid.png', animations: 'disabled' })
  await page.mouse.up({ button: 'right' })
  await expect(grid).toBeHidden()
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('b8:bar-npc-overrides:v1') || '{}').tirk)
  expect(saved.x * bounds.width / 100).toBeCloseTo(previewBox.x - bounds.x, 0)
  expect(saved.y * bounds.height / 100).toBeCloseTo(previewBox.y - bounds.y, 0)
  expect(saved.x).toBeCloseTo(Math.round((initial.x * bounds.width / 100 + 63) / 10) * 10 / bounds.width * 100, 5)
  expect(saved.y).toBeCloseTo(Math.round((initial.y * bounds.height / 100 + 34) / 10) * 10 / bounds.height * 100, 5)
})
