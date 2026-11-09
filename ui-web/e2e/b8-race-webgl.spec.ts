import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('WebGL renderer compiles links and draws every race without GL errors', async ({ page }) => {
  await page.goto(prototype)
  const result = await page.evaluate(() => {
    const canvas = document.createElement('canvas')
    const renderer = (window as any).B8WebGLRenderer.create({ canvas, onError: String })
    renderer.resize(320, 180, 1)
    const regions = Object.entries((window as any).B8RaceAnimationModel.EFFECT_IDS).map(([motion, effect], index) => ({
      id: motion, x: index * 42, y: 10, width: 38, height: 80, kind: 0,
      effect, color: [0.5, 0.8, 0.4], phase: index / 7, intensity: 0.16,
      hover: 0, open: 0, eventAge: 99,
    }))
    renderer.render({ time: 1.25, regions })
    const diagnostics = renderer.diagnostics()
    renderer.dispose()
    return diagnostics
  })
  expect(result.programLinked).toBe(true)
  expect(result.glError).toBe(0)
  expect(result.drawCalls).toBe(7)
})
