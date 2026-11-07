import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('NPC use explicit depth bands and keep hotspots above the composition', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-npc-sprite[data-npc-id="barkeeper"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveCSS('z-index', '40')
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveCSS('z-index', '40')
  await expect(page.locator('.social-hotspot').first()).toHaveCSS('z-index', '60')
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveCSS('z-index', '20')
})

test('furniture occludes rear NPCs while seated guests remain in front', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('[data-layer-id="bar-counter-front"]')).toHaveCSS('z-index', '30')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveAttribute('data-pose', 'seated')
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveAttribute('data-pose', 'seated')
  await expect(page.locator('.social-npc-sprite[data-npc-id="tirk"]')).toHaveAttribute('src', /tirk-seated\.png$/)
  await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).toHaveAttribute('src', /dors-seated\.png$/)
  await page.waitForFunction(() => {
    const images = [...document.querySelectorAll('.social-stage img')] as HTMLImageElement[]
    return images.length > 0 && images.every(image => image.complete && image.naturalWidth > 0 && !image.hidden)
  })
  await page.screenshot({ path: 'test-results/visual/b8-layered-bar-1440.png', fullPage: true, animations: 'disabled' })
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('[data-layer-id="government-table-front"]')).toHaveCSS('z-index', '30')
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveCSS('z-index', '20')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveCSS('z-index', '20')
  await page.waitForFunction(() => {
    const images = [...document.querySelectorAll('.social-stage img')] as HTMLImageElement[]
    return images.length > 0 && images.every(image => image.complete && image.naturalWidth > 0 && !image.hidden)
  })
  await page.screenshot({ path: 'test-results/visual/b8-layered-government-1440.png', fullPage: true, animations: 'disabled' })
})

test('dialogue cards stay separate on desktop and flow below the scene on mobile', async ({ page }) => {
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-dialogue-card')).toHaveCount(3)
  await expect(page.locator('.social-dialogue')).toHaveCSS('position', 'absolute')
  await expect(page.locator('.social-card-label')).toHaveText(['Говорящий', 'Реплика', 'Ответы'])
  const panel = (await page.locator('#popover').boundingBox())!
  const cards = await page.locator('.social-dialogue-card').evaluateAll(elements => elements.map(element => {
    const rect = element.getBoundingClientRect()
    return { left: rect.left, right: rect.right, top: rect.top, bottom: rect.bottom }
  }))
  for (const card of cards) {
    expect(card.left).toBeGreaterThanOrEqual(panel.x)
    expect(card.right).toBeLessThanOrEqual(panel.x + panel.width)
    expect(card.bottom).toBeLessThanOrEqual(panel.y + panel.height)
  }
  expect(cards[0].right).toBeLessThan(cards[1].left)
  expect(cards[1].right).toBeLessThan(cards[2].left)
  await page.waitForFunction(() => {
    const images = [...document.querySelectorAll('.social-stage img')] as HTMLImageElement[]
    return images.length > 0 && images.every(image => image.complete && image.naturalWidth > 0 && !image.hidden)
  })
  await page.screenshot({ path: 'test-results/visual/b8-dialogue-cards-bar-1440.png', fullPage: true, animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  await expect(page.locator('.social-dialogue')).toHaveCSS('position', 'static')
  await expect(page.locator('.social-actions button')).toHaveCount(3)
  await page.locator('[data-social-action="greeting"]').click()
  await expect(page.locator('.social-quote')).toContainText('Ну, заходи ещё')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.screenshot({ path: 'test-results/visual/b8-dialogue-cards-bar-390.png', fullPage: true, animations: 'disabled' })
  await page.locator('[data-social-action="accept-work"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сопровождение до Веги')
})

test('dialogue keeps one compact geometry across NPCs and bartender actions', async ({ page }) => {
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()

  async function geometry() {
    return page.evaluate(() => ({
      panelHeight: document.querySelector('#popover')!.getBoundingClientRect().height,
      dialogueHeight: document.querySelector('.social-dialogue')!.getBoundingClientRect().height,
      cardHeights: [...document.querySelectorAll('.social-dialogue-card')].map(card => card.getBoundingClientRect().height),
    }))
  }

  const initial = await geometry()
  expect(initial.dialogueHeight).toBeLessThanOrEqual(140)
  for (const npcId of ['tirk', 'dors', 'barkeeper']) {
    await page.locator(`[data-social-npc="${npcId}"]`).click()
    const current = await geometry()
    expect(current.panelHeight).toBe(initial.panelHeight)
    expect(current.dialogueHeight).toBe(initial.dialogueHeight)
    expect(new Set(current.cardHeights).size).toBe(1)
  }

  const answerGeometry = await page.locator('.social-answer-list').evaluate(list => ({
    clientHeight: list.clientHeight,
    scrollHeight: list.scrollHeight,
    listTop: list.getBoundingClientRect().top,
    listBottom: list.getBoundingClientRect().bottom,
    buttons: [...list.querySelectorAll('button')].map(button => ({
      top: button.getBoundingClientRect().top,
      bottom: button.getBoundingClientRect().bottom,
    })),
  }))
  expect(answerGeometry.scrollHeight).toBeLessThanOrEqual(answerGeometry.clientHeight + 1)
  for (const button of answerGeometry.buttons) {
    expect(button.top).toBeGreaterThanOrEqual(answerGeometry.listTop)
    expect(button.bottom).toBeLessThanOrEqual(answerGeometry.listBottom)
  }

  await page.locator('[data-social-action="hear-vega"]').click()
  expect(await geometry()).toEqual(initial)
  await page.locator('[data-social-action="accept-work"]').click()
  await expect(page.locator('.social-notice')).toContainText('Сопровождение до Веги')
  expect(await geometry()).toEqual(initial)
})

test('NPC labels stay above sprites and dialogue with connector lines', async ({ page }) => {
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  await expect(page.locator('.social-npc-label')).toHaveCount(3)
  const dialogueTop = (await page.locator('.social-dialogue').boundingBox())!.y

  for (const npcId of ['tirk', 'barkeeper', 'dors']) {
    const label = page.locator(`[data-npc-label="${npcId}"]`)
    await expect(label).toBeVisible()
    await expect(label).toHaveCSS('z-index', '80')
    await expect(label).toHaveCSS('pointer-events', 'none')
    const labelBox = (await label.boundingBox())!
    const hotspotBox = (await page.locator(`[data-social-npc="${npcId}"]`).boundingBox())!
    expect(labelBox.y + labelBox.height).toBeLessThan(hotspotBox.y)
    expect(labelBox.y + labelBox.height).toBeLessThan(dialogueTop)
    const connectorHeight = Number.parseFloat(await label.evaluate(element => getComputedStyle(element, '::after').height))
    expect(connectorHeight).toBeGreaterThan(0)
  }
})

test('a single answer keeps the same compact height as bartender answers', async ({ page }) => {
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  const bartenderHeights = await page.locator('.social-answer-list button').evaluateAll(buttons =>
    buttons.map(button => button.getBoundingClientRect().height),
  )
  expect(bartenderHeights).toHaveLength(3)

  await page.locator('[data-social-npc="dors"]').click()
  const singleHeight = (await page.locator('.social-answer-list button').boundingBox())!.height
  for (const height of bartenderHeights) {
    expect(singleHeight).toBeCloseTo(height, 1)
  }
})
