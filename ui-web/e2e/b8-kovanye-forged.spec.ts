import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function renderForged(page: Page, overrides: Record<string, unknown> = {}) {
  return page.evaluate((changes: Record<string, unknown>) => {
    const canvas = document.createElement('canvas')
    const renderer = window.B8WebGLRenderer.create({ canvas, onError: String })
    renderer.resize(160, 100, 1)
    const region = {
      id: 'forged-test', x: 20, y: 20, width: 120, height: 60, kind: 0,
      effect: 5, color: [0.9, 0.16, 0.08], steel: [47 / 255, 51 / 255, 56 / 255],
      brass: [164 / 255, 119 / 255, 66 / 255], pointer: [0.5, 0.5, 0],
      phase: 0.25, intensity: 0.18, hover: 0, open: 0, eventAge: 99,
      ...changes,
    }
    renderer.render({ time: 1.25, regions: [region] })
    const diagnostics = renderer.diagnostics()
    const signature = canvas.toDataURL()
    renderer.dispose()
    return { diagnostics, signature }
  }, overrides)
}

test('Kovanye preview URL selects the forged HUD and opt-in animation starts WebGL', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=kovanye&animate=1`)
  const state = await page.evaluate(() => ({
    palette: document.documentElement.dataset.palette,
    frame: document.documentElement.dataset.hudFrame,
    motion: document.documentElement.dataset.hudMotion,
    raceAnimation: document.documentElement.dataset.raceAnimation,
    renderer: window.b8RaceAnimation.debug(),
  }))
  expect(state).toMatchObject({
    palette: 'kovanye',
    frame: 'kovanye',
    motion: 'kovanye',
    raceAnimation: 'true',
  })
  expect(state.renderer.active).toBe(true)
  expect(state.renderer.lastError).toBe('')
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-preview-url.png', fullPage: true })
})

test('forged shader compiles and has no GL errors', async ({ page }) => {
  await page.goto(prototype)
  const result = await renderForged(page)
  expect(result.diagnostics.programLinked).toBe(true)
  expect(result.diagnostics.glError).toBe(0)
  expect(result.diagnostics.drawCalls).toBe(1)
})

test('pointer position changes forged heat and cooling returns to the identical idle frame', async ({ page }) => {
  await page.goto(prototype)
  const left = await renderForged(page, { pointer: [0.1, 0.5, 1], hover: 1 })
  const right = await renderForged(page, { pointer: [0.9, 0.5, 1], hover: 1 })
  const ignition = await renderForged(page, { eventAge: 0.1 })
  const cooling = await renderForged(page, { eventAge: 1.1 })
  const cooled = await renderForged(page, { eventAge: 2.0 })
  const idle = await renderForged(page, { eventAge: 99 })
  expect(left.signature).not.toBe(right.signature)
  expect(ignition.signature).not.toBe(cooling.signature)
  expect(cooled.signature).toBe(idle.signature)
})

test('forge press heats only the nearby rim instead of flashing the whole panel', async ({ page }) => {
  await page.goto(prototype)
  const capture = (eventAge: number) => page.evaluate((age: number) => {
    const canvas = document.createElement('canvas')
    const renderer = window.B8WebGLRenderer.create({ canvas, onError: String })
    renderer.resize(520, 100, 1)
    renderer.render({ time: 1.25, regions: [{
      id: 'wide-forged-panel', x: 20, y: 20, width: 480, height: 58, kind: 0,
      effect: 5, color: [0.9, 0.16, 0.08], steel: [47 / 255, 51 / 255, 56 / 255],
      brass: [164 / 255, 119 / 255, 66 / 255], pointer: [0.5, 0.5, 1],
      phase: 0.25, intensity: 0.18, hover: 0, open: 0, eventAge: age,
    }] })
    const gl = canvas.getContext('webgl2')!
    const pixel = (x: number, y: number) => {
      const value = new Uint8Array(4)
      gl.readPixels(x, canvas.height - 1 - y, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, value)
      return [...value]
    }
    const result = { near: pixel(260, 21), far: pixel(30, 21) }
    renderer.dispose()
    return result
  }, eventAge)
  const idle = await capture(99)
  const pressed = await capture(0.1)
  expect(pressed.near).not.toEqual(idle.near)
  expect(pressed.far).toEqual(idle.far)
})

test('custom accent changes heat without replacing steel and brass uniforms', async ({ page }) => {
  await page.goto(prototype)
  const red = await renderForged(page, { color: [0.9, 0.16, 0.08], eventAge: 0.4 })
  const green = await renderForged(page, { color: [0.16, 0.9, 0.3], eventAge: 0.4 })
  expect(red.signature).not.toBe(green.signature)
  const tokens = await page.evaluate(() => ({
    steel: window.B8UIConfig.hudMaterials.kovanye['--hud-steel-rgb'],
    brass: window.B8UIConfig.hudMaterials.kovanye['--hud-brass-rgb'],
  }))
  expect(tokens).toEqual({ steel: '47 51 56', brass: '164 119 66' })
})

test('real pointer movement heats a Kovanye utility and pointerdown fires a forge pulse', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => window.B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  const utility = page.locator('[data-utility="journal"]')
  const box = await utility.boundingBox()
  if (!box) throw new Error('journal utility has no bounds')
  await page.mouse.move(box.x + 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const left = await page.evaluate(() => {
    ;window.b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.mouse.move(box.x + box.width - 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const right = await page.evaluate(() => {
    ;window.b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(left).not.toBe(right)
  await page.mouse.down()
  const pressed = await page.evaluate(() => {
    ;window.b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-local-press.png', fullPage: true })
  await page.mouse.up()
  expect(pressed).not.toBe(right)
  await page.mouse.move(0, 0)
  await page.waitForTimeout(450)
  const cooled = await page.evaluate(() => {
    ;window.b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(cooled).not.toBe(pressed)
  await utility.evaluate(element => element.blur())
  await utility.focus()
  await page.waitForTimeout(220)
  const focused = await page.evaluate(() => {
    ;window.b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(focused).not.toBe(cooled)
})

test('opening a building links connector ignition target heat panel cooling and a quiet selected state', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto(prototype)
  await page.evaluate(() => window.B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => window.toggleBuilding('bar'))
  await expect.poll(() => page.evaluate(() => window.b8RaceAnimation.debug().connectorCount)).toBe(1)
  const capture = async (age: number, name: string) => {
    const signature = await page.evaluate((time: number) => {
      ;window.b8RaceAnimation.renderAt(time)
      return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
    }, age)
    await page.screenshot({ path: `test-results/visual/b8-kovanye-open-${name}.png`, fullPage: true })
    return signature
  }
  await page.evaluate(() => {
    ;window.b8RaceAnimation.openPanel('bar', 10)
    ;window.b8RaceAnimation.heatConnector('bar', 10)
  })
  const ignition = await capture(10.1, 'ignition')
  const arrival = await capture(10.8, 'arrival')
  const cooling = await capture(11.4, 'cooling')
  const quiet = await capture(12.0, 'quiet')
  expect(new Set([ignition, arrival, cooling, quiet]).size).toBe(4)
  expect(await page.evaluate(() => window.b8RaceAnimation.debug().pulseCount)).toBeLessThanOrEqual(2)
  await page.evaluate(() => {
    for (let index = 0; index < 8; index += 1) {
      ;window.b8RaceAnimation.openPanel('bar', 20)
      ;window.b8RaceAnimation.heatConnector('bar', 20)
    }
  })
  expect(await page.evaluate(() => window.b8RaceAnimation.debug().pulseCount)).toBe(2)
})

test('Kovanye visual matrix covers static animated mixed mobile and other races', async ({ page }) => {
  test.setTimeout(120000)
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    const size = `${viewport.width}x${viewport.height}`
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await page.evaluate(() => window.B8UI.apply({
      appearance: { frame: 'kovanye', motion: 'off', raceAnimation: false },
      paletteSettings: { space: 'kovanye', planet: 'kovanye' },
    }))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-static-${size}.png`, fullPage: true })
    await page.evaluate(() => window.B8UI.apply({
      appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    }))
    await page.evaluate(() => window.openBuilding('archive'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-government-${size}.png`, fullPage: true })
    await page.evaluate(() => window.openBuilding('bar'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-bar-${size}.png`, fullPage: true })
    await page.evaluate(() => window.openBuilding('settings'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-settings-${size}.png`, fullPage: true })
    await page.evaluate(() => window.openBuilding('inventory'))
    await expect(page.locator('.inventory-transfer button:disabled')).toBeVisible()
    await expect(page.locator('.inventory-transfer button:disabled')).toHaveCSS('opacity', '0.45')
    await page.screenshot({ path: `test-results/visual/b8-kovanye-disabled-${size}.png`, fullPage: true })
    await page.evaluate(() => window.B8UI.apply({
      appearance: { frame: 'ksi', motion: 'kovanye', raceAnimation: true },
      paletteSettings: { space: 'morn', planet: 'morn' },
    }))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-mixed-${size}.png`, fullPage: true })
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  }
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(prototype)
  await page.evaluate(() => window.B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => window.openBuilding('settings'))
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-mobile-390x844.png', fullPage: true })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.evaluate(raceId => window.B8UI.apply({
      appearance: { frame: raceId, motion: raceId, raceAnimation: true },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.evaluate(() => window.openBuilding('journal'))
    await page.screenshot({ path: `test-results/visual/b8-kovanye-regression-${race}.png`, fullPage: true })
  }
})
