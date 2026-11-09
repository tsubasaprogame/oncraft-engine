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


test('race animation is off by default and one transparent layer collects modular regions', async ({ page }) => {
  await page.goto(prototype)
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await expect(page.locator('html')).toHaveAttribute('data-race-animation', 'true')
  const debug = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  expect(debug.rafActive).toBe(true)
  expect(debug.dpr).toBeLessThanOrEqual(1.5)
  expect(debug.regionCount).toBeGreaterThan(8)
  expect(await page.locator('.b8-race-animation-canvas').evaluate(el => getComputedStyle(el).pointerEvents)).toBe('none')
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().openPanels)).toBe(1)
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-setting="race-animation"]')).toBeVisible()
  await page.locator('[data-setting="race-animation"] input').uncheck()
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).rafActive).toBe(false)
})

test('closed panels release their animated regions after the exit transition', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().openPanels)).toBe(1)
  await page.evaluate(() => {
    ;(window as any).closeBuilding()
    ;(window as any).b8RaceAnimation.renderAt(1)
  })
  await expect(page.locator('#popover')).toBeHidden()
  await page.evaluate(() => (window as any).b8RaceAnimation.renderAt(3))
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).openPanels).toBe(0)
})

test('frame coordinates remain in CSS pixels when DPR is 1.5', async ({ page }) => {
  await page.goto(prototype)
  const samples = await page.evaluate(() => {
    const width = 120
    const height = 90
    const region = {
      id: 'dpr-frame', x: 20, y: 20, width: 80, height: 50, kind: 0,
      effect: 2, color: [1, 1, 1], phase: 0, intensity: 0.18,
      hover: 0, open: 0, eventAge: 99,
    }
    const renderAtDpr = (dpr: number) => {
      const canvas = document.createElement('canvas')
      const renderer = (window as any).B8WebGLRenderer.create({ canvas, onError: String })
      renderer.resize(width, height, dpr)
      renderer.render({ time: 1.25, regions: [region] })
      const gl = canvas.getContext('webgl2')!
      const intensity = (x: number, y: number) => {
        const pixel = new Uint8Array(4)
        gl.readPixels(Math.floor(x * dpr), Math.floor((height - y) * dpr), 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, pixel)
        return pixel[0]
      }
      const result = {
        left: intensity(21.5, 45), top: intensity(60, 21.5), right: intensity(98.5, 45),
        bottom: intensity(60, 68.5), center: intensity(60, 45),
      }
      renderer.dispose()
      return result
    }
    return { standard: renderAtDpr(1), scaled: renderAtDpr(1.5) }
  })
  for (const [label, sample] of Object.entries(samples)) {
    expect(sample.left, `${label}: ${JSON.stringify(samples)}`).toBeGreaterThan(0)
    expect(sample.top, `${label}: ${JSON.stringify(samples)}`).toBeGreaterThan(0)
    expect(sample.right, `${label}: ${JSON.stringify(samples)}`).toBeGreaterThan(0)
    expect(sample.bottom, `${label}: ${JSON.stringify(samples)}`).toBeGreaterThan(0)
    expect(sample.center, `${label}: ${JSON.stringify(samples)}`).toBe(0)
  }
})

test('connector follows the existing building path and all races have distinct frames', async ({ page }) => {
  const signatures = new Set<string>()
  for (const race of ['human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green']) {
    await page.goto(prototype)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { motion: raceId, raceAnimation: true },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.evaluate(() => (window as any).setCityActive('bar'))
    await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().connectorCount)).toBe(1)
    const signature = await page.evaluate(() => {
      ;(window as any).b8RaceAnimation.renderAt(2.5)
      return (document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement).toDataURL()
    })
    expect(signature.length).toBeGreaterThan(1000)
    signatures.add(signature)
    await page.screenshot({ path: `test-results/visual/b8-webgl-${race}-city.png`, fullPage: true })
  }
  expect(signatures.size).toBe(7)
})

test('reduced motion and context loss preserve static B8 and context restoration recovers once', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.emulateMedia({ reducedMotion: 'no-preference' })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  await page.evaluate(() => {
    const canvas = document.querySelector('.b8-race-animation-canvas') as HTMLCanvasElement
    const extension = canvas.getContext('webgl2')!.getExtension('WEBGL_lose_context')!
    ;(window as any).__restoreB8Context = () => extension.restoreContext()
    extension.loseContext()
  })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toBeHidden()
  await page.evaluate(() => (window as any).__restoreB8Context())
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).rafActive).toBe(true)
})

test('repeated toggles create no duplicate canvas observers or animation loops', async ({ page }) => {
  await page.goto(prototype)
  for (let index = 0; index < 6; index += 1) {
    await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
    await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: false } }))
  }
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(1)
  const first = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  await page.waitForTimeout(1200)
  const second = await page.evaluate(() => (window as any).b8RaceAnimation.debug())
  expect(second.frameCount).toBeGreaterThan(first.frameCount)
  expect(second.frameCount - first.frameCount).toBeLessThanOrEqual(45)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).rafActive).toBe(false)
  await page.evaluate(() => {
    ;(window as any).b8RaceAnimation.destroy()
    ;(window as any).b8RaceAnimation.destroy()
  })
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
})

test('no WebGL2 leaves settings and building controls fully usable', async ({ page }) => {
  await page.addInitScript(() => {
    const original = HTMLCanvasElement.prototype.getContext
    HTMLCanvasElement.prototype.getContext = function (type: string, ...args: any[]) {
      if (type === 'webgl2') return null
      return original.call(this, type, ...args)
    } as typeof original
  })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  expect((await page.evaluate(() => (window as any).b8RaceAnimation.debug())).lastError).toContain('WebGL2 unavailable')
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-setting="race-animation"]')).toBeVisible()
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toBeHidden()
})

test('visual acceptance covers every race panels mixed presets and responsive fallback', async ({ page }) => {
  test.setTimeout(120000)
  const races = ['human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green']
  await page.setViewportSize({ width: 1440, height: 900 })
  for (const race of races) {
    await page.goto(prototype)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { motion: raceId, raceAnimation: true, reducedMotion: false },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await page.evaluate(() => {
      ;(window as any).openBuilding('journal')
      ;(window as any).b8RaceAnimation.renderAt(2.5)
    })
    await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
    await page.screenshot({ path: `test-results/visual/b8-webgl-${race}-journal.png`, fullPage: true })
  }
  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    await page.setViewportSize(viewport)
    const size = `${viewport.width}x${viewport.height}`
    await page.goto(prototype)
    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'ksi', motion: 'kovanye', raceAnimation: true, reducedMotion: false },
      paletteSettings: { space: 'morn', planet: 'morn' },
    }))
    await expect(page.locator('html')).toHaveAttribute('data-hud-frame', 'ksi')
    await expect(page.locator('html')).toHaveAttribute('data-hud-motion', 'kovanye')
    await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
    await page.evaluate(() => (window as any).setCityActive('bar'))
    await expect.poll(() => page.evaluate(() => (window as any).b8RaceAnimation.debug().connectorCount)).toBe(1)
    await page.screenshot({ path: `test-results/visual/b8-webgl-mixed-${size}.png`, fullPage: true })

    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'auto', motion: 'classic-green', raceAnimation: true, reducedMotion: false },
      paletteSettings: { space: 'classic-green', planet: 'classic-green' },
    }))
    await page.screenshot({ path: `test-results/visual/b8-webgl-classic-${size}.png`, fullPage: true })

    await page.evaluate(() => (window as any).B8UI.apply({
      appearance: { frame: 'auto', motion: 'ksi', raceAnimation: true, reducedMotion: true },
      paletteSettings: { space: 'ksi', planet: 'ksi' },
    }))
    await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
    await page.screenshot({ path: `test-results/visual/b8-webgl-reduced-${size}.png`, fullPage: true })
  }
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { motion: 'ksi', raceAnimation: true, reducedMotion: false },
    paletteSettings: { space: 'ksi', planet: 'ksi' },
  }))
  await page.evaluate(() => (window as any).openBuilding('bar'))
  await page.screenshot({ path: 'test-results/visual/b8-webgl-mobile-social-390x844.png', fullPage: true })
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await page.screenshot({ path: 'test-results/visual/b8-webgl-mobile-settings-390x844.png', fullPage: true })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
