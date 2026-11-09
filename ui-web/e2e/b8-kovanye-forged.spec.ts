import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

async function renderForged(page: any, overrides: Record<string, unknown> = {}) {
  return page.evaluate((changes: Record<string, unknown>) => {
    const canvas = document.createElement('canvas')
    const renderer = (window as any).B8WebGLRenderer.create({ canvas, onError: String })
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

test('custom accent changes heat without replacing steel and brass uniforms', async ({ page }) => {
  await page.goto(prototype)
  const red = await renderForged(page, { color: [0.9, 0.16, 0.08], eventAge: 0.4 })
  const green = await renderForged(page, { color: [0.16, 0.9, 0.3], eventAge: 0.4 })
  expect(red.signature).not.toBe(green.signature)
  const tokens = await page.evaluate(() => ({
    steel: (window as any).B8UIConfig.hudMaterials.kovanye['--hud-steel-rgb'],
    brass: (window as any).B8UIConfig.hudMaterials.kovanye['--hud-brass-rgb'],
  }))
  expect(tokens).toEqual({ steel: '47 51 56', brass: '164 119 66' })
})

test('real pointer movement heats a Kovanye utility and pointerdown fires a forge pulse', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  const utility = page.locator('[data-utility="journal"]')
  const box = await utility.boundingBox()
  if (!box) throw new Error('journal utility has no bounds')
  await page.mouse.move(box.x + 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const left = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.mouse.move(box.x + box.width - 4, box.y + box.height / 2)
  await page.waitForTimeout(220)
  const right = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(left).not.toBe(right)
  await page.mouse.down()
  const pressed = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  await page.mouse.up()
  expect(pressed).not.toBe(right)
  await page.mouse.move(0, 0)
  await page.waitForTimeout(450)
  const cooled = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(cooled).not.toBe(pressed)
  await utility.evaluate(element => element.blur())
  await utility.focus()
  await page.waitForTimeout(220)
  const focused = await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.renderAt(2.5)
    return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
  })
  expect(focused).not.toBe(cooled)
})

test('opening a building links connector ignition target heat panel cooling and a quiet selected state', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).toggleBuilding('bar'))
  await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().connectorCount)).toBe(1)
  const capture = async (age: number, name: string) => {
    const signature = await page.evaluate((time: number) => {
      ;(window as any).b8RaceAnimation.renderAt(time)
      return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
    }, age)
    await page.screenshot({ path: `test-results/visual/b8-kovanye-open-${name}.png`, fullPage: true })
    return signature
  }
  await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.openPanel('bar', 10)
    ;(window as any).b8RaceAnimation.heatConnector('bar', 10)
  })
  const ignition = await capture(10.1, 'ignition')
  const arrival = await capture(10.8, 'arrival')
  const cooling = await capture(11.4, 'cooling')
  const quiet = await capture(12.0, 'quiet')
  expect(new Set([ignition, arrival, cooling, quiet]).size).toBe(4)
  expect(await page.evaluate(() => (window as any).b8RaceAnimation.debug().pulseCount)).toBeLessThanOrEqual(2)
  await page.evaluate(() => {
    for (let index = 0; index < 8; index += 1) {
      ;(window as any).b8RaceAnimation.openPanel('bar', 20)
      ;(window as any).b8RaceAnimation.heatConnector('bar', 20)
    }
  })
  expect(await page.evaluate(() => (window as any).b8RaceAnimation.debug().pulseCount)).toBe(2)
})
