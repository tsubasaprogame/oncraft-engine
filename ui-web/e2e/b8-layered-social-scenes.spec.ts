import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function enableEditor(page: import('@playwright/test').Page) {
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  await page.locator('[data-settings-tab="editor"]').click()
  await page.locator('[data-editor-toggle]').click()
}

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
  await page.addInitScript(() => { Math.random = () => 0 })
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
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveAttribute('data-pose', 'standing')
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveAttribute('data-placement', 'standing-left')
  await expect(page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')).toHaveAttribute('src', /iria-veres\.png$/)
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveAttribute('data-pose', 'seated')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveAttribute('data-placement', 'seated-left')
  await expect(page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')).toHaveAttribute('src', /mark-sollen-seated\.png$/)
  await page.waitForFunction(() => {
    const images = [...document.querySelectorAll('.social-stage img')] as HTMLImageElement[]
    return images.length > 0 && images.every(image => image.complete && image.naturalWidth > 0 && !image.hidden)
  })
  await page.screenshot({ path: 'test-results/visual/b8-layered-government-1440.png', fullPage: true, animations: 'disabled' })
})

test('government mirrors NPCs and uses the remaining seated and standing places', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0.999999 })
  await page.goto(prototype)
  await page.locator('[data-building="archive"]').click()
  const iria = page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')
  const mark = page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')
  await expect(iria).toHaveAttribute('data-placement', 'seated-right')
  await expect(iria).toHaveAttribute('data-pose', 'seated')
  await expect(iria).toHaveAttribute('data-mirrored', 'true')
  await expect(iria).toHaveCSS('transform', 'matrix(-1, 0, 0, 1, 0, 0)')
  await expect(mark).toHaveAttribute('data-placement', 'standing-right')
  await expect(mark).toHaveAttribute('data-pose', 'standing')
  await expect(mark).toHaveAttribute('data-mirrored', 'true')
  await expect(mark).toHaveAttribute('src', /mark-sollen\.png$/)
  await expect(mark).toHaveCSS('transform', 'matrix(-1, 0, 0, 1, 0, 0)')
  await page.waitForFunction(() => {
    const images = [...document.querySelectorAll('.social-stage img')] as HTMLImageElement[]
    return images.length > 0 && images.every(image => image.complete && image.naturalWidth > 0 && !image.hidden)
  })
  await page.screenshot({ path: 'test-results/visual/b8-layered-government-mirrored-1440.png', fullPage: true, animations: 'disabled' })
})

test('government rearranges on entry but stays fixed during dialogue', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0 })
  await page.goto(prototype)
  await page.locator('[data-building="archive"]').click()
  const iria = page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')
  await expect(iria).toHaveAttribute('data-placement', 'standing-left')

  await page.evaluate(() => { Math.random = () => 0.999999 })
  await page.locator('#popover .close').click()
  await page.locator('.building[data-building="archive"]').click()
  await expect(iria).toHaveAttribute('data-placement', 'seated-right')
  const mark = page.locator('.social-npc-sprite[data-npc-id="mark-sollen"]')
  await expect(mark).toHaveAttribute('data-placement', 'standing-right')

  await page.evaluate(() => { Math.random = () => 0 })
  await page.locator('[data-social-npc="mark-sollen"]').click()
  await expect(iria).toHaveAttribute('data-placement', 'seated-right')
  await expect(mark).toHaveAttribute('data-placement', 'standing-right')
})

test('government NPCs can be moved with right drag and keep their saved positions', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0 })
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="archive"]').click()
  const hotspot = page.locator('[data-social-npc="iria-veres"]')
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + 60, box.y + box.height / 2 + 30, { steps: 5 })
  await page.mouse.up({ button: 'right' })
  const saved = await page.evaluate(() => {
    const raw = localStorage.getItem('b8:government-place-overrides:v1')
    return raw ? JSON.parse(raw) : null
  })
  expect(saved).not.toBeNull()
  expect(saved['standing-left'].x).toBeGreaterThan(10)
  expect(saved['standing-left'].y).toBeGreaterThan(12)

  await page.reload()
  await page.locator('[data-building="archive"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="iria-veres"]')
  expect(Number.parseFloat(await sprite.evaluate(element => (element as HTMLElement).style.left))).toBeCloseTo(saved['standing-left'].x, 3)
  expect(Number.parseFloat(await sprite.evaluate(element => (element as HTMLElement).style.top))).toBeCloseTo(saved['standing-left'].y, 3)
})

test('bar NPCs can be moved with right drag and keep their saved positions', async ({ page }) => {
  await page.goto(prototype)
  await enableEditor(page)
  await page.locator('[data-building="bar"]').click()
  const hotspot = page.locator('[data-social-npc="tirk"]')
  const box = (await hotspot.boundingBox())!
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width / 2 + 40, box.y + box.height / 2 + 20, { steps: 5 })
  await page.mouse.up({ button: 'right' })
  const saved = await page.evaluate(() => {
    const raw = localStorage.getItem('b8:bar-npc-overrides:v1')
    return raw ? JSON.parse(raw) : null
  })
  expect(saved).not.toBeNull()
  expect(saved.tirk.x).toBeGreaterThan(19)
  expect(saved.tirk.y).toBeGreaterThan(28)

  await page.reload()
  await page.locator('[data-building="bar"]').click()
  const sprite = page.locator('.social-npc-sprite[data-npc-id="tirk"]')
  expect(Number.parseFloat(await sprite.evaluate(element => (element as HTMLElement).style.left))).toBeCloseTo(saved.tirk.x, 3)
  expect(Number.parseFloat(await sprite.evaluate(element => (element as HTMLElement).style.top))).toBeCloseTo(saved.tirk.y, 3)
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


test('default NPC anchors match the visual 10px reference grid', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0 })
  await page.goto(prototype)
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.locator('[data-building="bar"]').click()
  const bar = await page.locator('.social-stage').boundingBox()
  expect([Math.round(bar!.width), Math.round(bar!.height)]).toEqual([1038, 518])
  const expectedBar = { tirk: [200, 150], barkeeper: [450, 90], dors: [710, 140] }
  for (const [id, [x, y]] of Object.entries(expectedBar)) {
    const point = await page.locator(`[data-social-npc="${id}"]`).evaluate((element, bounds) => ({
      x: parseFloat((element as HTMLElement).style.left) * bounds.width / 100,
      y: parseFloat((element as HTMLElement).style.top) * bounds.height / 100,
    }), bar)
    expect(point.x).toBeCloseTo(x, 0)
    expect(point.y).toBeCloseTo(y, 0)
  }
  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  const expectedGovernment = { 'standing-left': [100, 60], 'seated-left': [350, 100] }
  for (const [placement, [x, y]] of Object.entries(expectedGovernment)) {
    const point = await page.locator(`[data-placement="${placement}"]`).evaluate((element, bounds) => ({
      x: parseFloat((element as HTMLElement).style.left) * bounds.width / 100,
      y: parseFloat((element as HTMLElement).style.top) * bounds.height / 100,
    }), bar)
    expect(point.x).toBeCloseTo(x, 0)
    expect(point.y).toBeCloseTo(y, 0)
  }
})


test('answer accents follow action semantics rather than list position', async ({ page }) => {
  await page.goto(prototype)
  await page.locator('[data-building="bar"]').click()
  const greeting = page.locator('[data-social-action="greeting"]')
  const question = page.locator('[data-social-action="hear-vega"]')
  const accept = page.locator('[data-social-action="accept-work"]')
  await expect(greeting).toHaveAttribute('data-action-role', 'secondary')
  await expect(question).toHaveAttribute('data-action-role', 'secondary')
  await expect(accept).toHaveAttribute('data-action-role', 'primary')
  const neutralStyles = await page.locator('.social-answer-list [data-action-role="secondary"]').evaluateAll(buttons =>
    buttons.map(button => {
      const style = getComputedStyle(button)
      return { border: style.borderColor, color: style.color }
    }),
  )
  expect(new Set(neutralStyles.map(style => `${style.border}|${style.color}`)).size).toBe(1)

  await page.evaluate(() => (window as any).eval(`
    const keeper = socialScenes.bar.npcs.find(npc => npc.id === 'barkeeper');
    keeper.actions = [keeper.actions[2], keeper.actions[0], keeper.actions[1]];
    openBuilding('bar');
  `))
  await expect(page.locator('[data-social-action="greeting"]')).toHaveAttribute('data-action-role', 'secondary')
  await expect(page.locator('[data-social-action="accept-work"]')).toHaveAttribute('data-action-role', 'primary')

  await page.locator('#popover .close').click()
  await page.locator('[data-building="archive"]').click()
  await expect(page.locator('[data-social-action="deliver-package"]')).toHaveAttribute('data-action-role', 'primary')
})
