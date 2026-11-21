import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function editor(page: Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
}

async function center(page: Page, selector: string) {
  const box = (await page.locator(selector).boundingBox())!
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 }
}

test('free placement persists, normal click works and reset restores the dock', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="search"]'), frame = (await page.locator('.frame').boundingBox())!
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.46, frame.y + frame.height * 0.38, { steps: 8 })
  await page.mouse.up()
  const search = page.locator('[data-utility="search"]')
  await expect(search).toHaveClass(/hud-free-icon/)
  await expect(page.locator('#popover')).toBeHidden()
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeTruthy()
  await page.reload()
  await expect(search).toHaveClass(/hud-free-icon/)
  await search.click()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'search')
  await page.locator('#popover .close').click()
  await editor(page)
  await search.click()
  await page.locator('#editor-reset-utility').click()
  await expect(search).not.toHaveClass(/hud-free-icon/)
  expect(await page.evaluate(() => JSON.parse(localStorage.getItem('b8:hud-layout:v1')!).free.search)).toBeUndefined()
})

test('dock drop shifts siblings and free icon can return without firing its action', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const from = await center(page, '[data-utility="news"]'), to = await center(page, '[data-utility="pilots"]')
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(to.x + 8, to.y, { steps: 8 })
  await page.mouse.up()
  const order = await page.locator('.utilities [data-utility]').evaluateAll(nodes => nodes.map(node => node.getAttribute('data-utility')))
  expect(order.indexOf('news')).toBeGreaterThan(order.indexOf('ship'))
  expect(order.indexOf('news')).toBeGreaterThan(order.indexOf('pilots'))
  await expect(page.locator('#popover')).toBeHidden()
  expect(new Set(order).size).toBe(order.length)

  const news = page.locator('[data-utility="news"]'), frame = (await page.locator('.frame').boundingBox())!
  const reordered = await center(page, '[data-utility="news"]')
  await page.mouse.move(reordered.x, reordered.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.52, frame.y + frame.height * 0.42, { steps: 6 })
  await page.mouse.up()
  await expect(news).toHaveClass(/hud-free-icon/)

  const free = await center(page, '[data-utility="news"]'), dock = await center(page, '[data-utility="pilots"]')
  await page.mouse.move(free.x, free.y)
  await page.mouse.down()
  await page.mouse.move(dock.x, dock.y, { steps: 6 })
  await page.mouse.up()
  await expect(news).not.toHaveClass(/hud-free-icon/)
  await expect(page.locator('#popover')).toBeHidden()
})


test('pointer cancel restores the saved layout and resize keeps free icons reachable', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const search = page.locator('[data-utility="search"]')
  const before = await page.evaluate(() => localStorage.getItem('b8:hud-layout:v1'))
  await search.evaluate(el => el.addEventListener('pointerdown', event => { window.__hudTestPointerId = (event as PointerEvent).pointerId }, { once: true }))
  const from = await center(page, '[data-utility="search"]')
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(from.x + 140, from.y - 130, { steps: 6 })
  const pointerId = await page.evaluate(() => window.__hudTestPointerId)
  await search.evaluate((el, id) => el.dispatchEvent(new PointerEvent('pointercancel', { pointerId: id, bubbles: true })), pointerId)
  await page.mouse.up()
  await expect(page.locator('.hud-drag-ghost')).toHaveCount(0)
  expect(await page.evaluate(() => localStorage.getItem('b8:hud-layout:v1'))).toBe(before)

  const frame = (await page.locator('.frame').boundingBox())!
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(frame.x + frame.width * 0.85, frame.y + frame.height * 0.55, { steps: 6 })
  await page.mouse.up()
  await expect(search).toHaveClass(/hud-free-icon/)
  await page.screenshot({ path: 'test-results/visual/b8-hud-layout-editor-free.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  const iconBox = (await search.boundingBox())!, resizedFrame = (await page.locator('.frame').boundingBox())!
  expect(iconBox.x).toBeGreaterThanOrEqual(resizedFrame.x)
  expect(iconBox.y).toBeGreaterThanOrEqual(resizedFrame.y)
  expect(iconBox.x + iconBox.width).toBeLessThanOrEqual(resizedFrame.x + resizedFrame.width)
  expect(iconBox.y + iconBox.height).toBeLessThanOrEqual(resizedFrame.y + resizedFrame.height)
})

test('dock insertion follows the target half instead of jumping to the nearest icon', async ({ page }) => {
  for (const side of ['left', 'right']) {
    await page.goto(prototype)
    await editor(page)
    const from = await center(page, '[data-utility="news"]'), to = await center(page, '[data-utility="pilots"]')
    await page.mouse.move(from.x, from.y)
    await page.mouse.down()
    await page.mouse.move(to.x + (side === 'right' ? 12 : -12), to.y, { steps: 8 })
    await expect(page.locator('#hud-drop-grid')).toBeVisible()
    await page.mouse.up()
    const order = await page.locator('.utilities [data-utility]').evaluateAll(nodes => nodes.map(node => node.getAttribute('data-utility')))
    expect(order.indexOf('news') < order.indexOf('pilots')).toBe(side === 'left')
  }
})

test('free drag shows a translucent grid, suppresses native navigation and snaps to the highlighted cell', async ({ page }) => {
  await page.goto(prototype)
  await editor(page)
  const search = page.locator('[data-utility="search"]')
  const nativeDefaults = await search.evaluate(node => {
    const drag = new DragEvent('dragstart', { bubbles: true, cancelable: true })
    const back = new MouseEvent('auxclick', { bubbles: true, cancelable: true, button: 4 })
    node.dispatchEvent(drag)
    node.dispatchEvent(back)
    return { drag: drag.defaultPrevented, back: back.defaultPrevented }
  })
  expect(nativeDefaults).toEqual({ drag: true, back: true })

  const from = await center(page, '[data-utility="search"]'), frame = (await page.locator('.frame').boundingBox())!
  const target = { x: frame.x + frame.width * 0.46, y: frame.y + frame.height * 0.38 }
  await page.mouse.move(from.x, from.y)
  await page.mouse.down()
  await page.mouse.move(target.x, target.y, { steps: 8 })
  const grid = page.locator('#hud-drop-grid')
  await expect(grid).toBeVisible()
  await expect(grid).toHaveAttribute('data-target', 'free')
  const ghost = page.locator('.hud-drag-ghost')
  await expect(ghost).toHaveCSS('opacity', '0.72')
  expect(await ghost.evaluate(node => getComputedStyle(node).transform)).toBe('matrix(1, 0, 0, 1, -17, -17)')
  const ghostBox = (await ghost.boundingBox())!
  expect(ghostBox.x + ghostBox.width / 2).toBeCloseTo(target.x, 1)
  expect(ghostBox.y + ghostBox.height / 2).toBeCloseTo(target.y, 1)
  await page.screenshot({ path: 'test-results/visual/b8-hud-layout-drag-grid.png', animations: 'disabled' })
  await page.mouse.up()
  await expect(grid).toBeHidden()
  const expected = await page.evaluate(({ x, y }) => {
    const frame = document.querySelector('.frame')!.getBoundingClientRect(), step = 40
    const snap = (value: number, size: number) => Math.max(step / 2, Math.min(size - step / 2, Math.round((value - step / 2) / step) * step + step / 2))
    return { x: frame.left + snap(x - frame.left, frame.width), y: frame.top + snap(y - frame.top, frame.height) }
  }, target)
  const box = (await search.boundingBox())!
  expect(box.x + box.width / 2).toBeCloseTo(expected.x, 0)
  expect(box.y + box.height / 2).toBeCloseTo(expected.y, 0)
})
