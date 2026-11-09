import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('three existing dock groups have non-interactive material frames', async ({ page }) => {
  await page.goto(prototype)
  const modules = page.locator('.city-bottom > [data-hud-module]')
  await expect(modules).toHaveCount(3)
  await expect(modules.nth(0)).toHaveAttribute('data-hud-module', 'navigation')
  await expect(modules.nth(1)).toHaveAttribute('data-hud-module', 'context')
  await expect(modules.nth(2)).toHaveAttribute('data-hud-module', 'commands')
  for (let index = 0; index < 3; index += 1) {
    const module = modules.nth(index)
    await expect(module).toHaveCSS('position', 'relative')
    expect(await module.evaluate(el => getComputedStyle(el, '::before').pointerEvents)).toBe('none')
    expect(await module.evaluate(el => getComputedStyle(el).boxShadow)).not.toBe('none')
  }
  await expect(page.locator('#turn-action')).toBeVisible()
  await expect(page.locator('#context-action')).toBeVisible()
})

test('dock controls share one aligned slot grid in city and space', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  for (const mode of ['city', 'space']) {
    if (mode === 'space') await page.evaluate(() => (window as any).enterSpace())
    const slots = await page.locator('.utilities > .utility.icon-button:visible').evaluateAll(nodes => nodes.map(node => {
      const rect = node.getBoundingClientRect()
      return { x: rect.x, y: rect.y, width: rect.width, height: rect.height }
    }))
    expect(slots.length).toBeGreaterThan(5)
    for (const slot of slots) {
      expect(slot.width).toBe(34)
      expect(slot.height).toBe(34)
      expect(slot.y).toBe(slots[0].y)
    }
    for (let index = 1; index < slots.length; index += 1) {
      expect(slots[index].x - slots[index - 1].x).toBe(40)
    }
    const controls = await page.locator('.menu-launcher, #context-action, #turn-action').evaluateAll(nodes => nodes.map(node => node.getBoundingClientRect().height))
    expect(controls).toEqual([34, 34, 34])
  }
})

test('shared dock icons stay on one baseline and keep their leading positions between city and space', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  const readSlots = () => page.locator('.utilities > .utility.icon-button:visible').evaluateAll(nodes => Object.fromEntries(nodes.map(node => {
    const rect = node.getBoundingClientRect()
    return [node.getAttribute('data-utility'), { x: rect.x, y: rect.y, width: rect.width, height: rect.height }]
  })))
  const city = await readSlots()
  await page.evaluate(() => (window as any).enterSpace())
  const space = await readSlots()
  for (const [id, geometry] of Object.entries(city)) {
    expect(space[id], id).toMatchObject({ y: geometry.y, width: geometry.width, height: geometry.height })
  }
  for (const id of ['news', 'search', 'ship', 'pilots', 'inventory', 'journal']) {
    expect(space[id].x, id).toBe(city[id].x)
  }
})

test('unread markers do not change the shared slot material', async ({ page }) => {
  await page.goto(prototype)
  for (const mode of ['city', 'space']) {
    if (mode === 'space') await page.evaluate(() => (window as any).enterSpace())
    const styles = await page.locator('.utilities > .utility.icon-button:visible').evaluateAll(nodes => nodes.map(node => {
      const style = getComputedStyle(node)
      return { border: style.borderColor, background: style.backgroundColor, radius: style.borderRadius }
    }))
    expect(new Set(styles.map(style => `${style.border}|${style.background}|${style.radius}`)).size).toBe(1)
  }
})

test('popover uses the shared material surface in city and space palettes', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'morn', planet: 'ksi' })))
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('news'))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'ksi')
  await expect(page.locator('#popover')).toHaveCSS('position', 'absolute')
  expect(await page.locator('#popover').evaluate(el => getComputedStyle(el).backgroundImage)).toContain('linear-gradient')
  await page.evaluate(() => { (window as any).closeBuilding(); (window as any).enterSpace(); (window as any).openBuilding('news') })
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  await expect(page.locator('#popover')).toBeVisible()
})


test('panel exit is cancelable by immediate reopen and motion tokens are applied', async ({ page }) => {
  await page.goto(prototype)
  const tokens = await page.evaluate(() => ({
    press: document.documentElement.style.getPropertyValue('--b8-motion-press'),
    hover: document.documentElement.style.getPropertyValue('--b8-motion-hover'),
    panel: document.documentElement.style.getPropertyValue('--b8-motion-panel'),
    stagger: document.documentElement.style.getPropertyValue('--b8-motion-stagger'),
  }))
  expect(tokens).toEqual({ press: '100ms', hover: '140ms', panel: '200ms', stagger: '28ms' })
  await page.evaluate(() => (window as any).openBuilding('news'))
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toHaveClass(/hud-closing/)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'journal')
  await expect(page.locator('#popover')).not.toHaveClass(/hud-closing/)
  await page.waitForTimeout(260)
  await expect(page.locator('#popover')).toBeVisible()
})

test('reduced motion removes decorative transitions and hides immediately', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('news'))
  await expect(page.locator('#popover')).toHaveCSS('animation-name', 'none')
  await page.locator('#popover .close').click()
  await expect(page.locator('#popover')).toBeHidden()
  await page.evaluate(() => (window as any).enterSpace())
  await expect(page.locator('#space-scene')).toHaveCSS('animation-name', 'none')
})

test('material HUD visual matrix remains stable', async ({ page }) => {
  for (const race of ['human', 'ksi']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.screenshot({ path: `test-results/visual/b8-material-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-material-${race}-space.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).setB8EditorMode(true))
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
  await page.screenshot({ path: 'test-results/visual/b8-material-editor.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => (window as any).setB8EditorMode(false))
})

test('race materials reach large modules without intercepting controls', async ({ page }) => {
  const signatures = new Set<string>()
  for (const race of ['human', 'ksi', 'morn', 'kovanye']) {
    await page.goto(`${prototype}?race=${race}`)
    await page.evaluate(raceId => (window as any).changeB8Palette('planet', raceId), race)
    await expect(page.locator('html')).toHaveAttribute('data-palette', race)
    const module = page.locator('[data-hud-module="context"]')
    const style = await module.evaluate(element => ({
      image: getComputedStyle(element).backgroundImage,
      rim: getComputedStyle(element).borderTopColor,
      radius: getComputedStyle(element).borderTopLeftRadius,
      afterEvents: getComputedStyle(element, '::after').pointerEvents,
    }))
    expect(style.image).not.toBe('none')
    expect(style.afterEvents).toBe('none')
    signatures.add(`${style.image}|${style.rim}|${style.radius}`)
    await page.screenshot({
      path: `test-results/visual/b8-material-v2-${race}.png`,
      fullPage: true,
      animations: 'disabled',
    })
  }
  expect(signatures.size).toBe(4)
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('[data-utility="journal"]')).toHaveClass(/active/)
  await expect(page.locator('[data-hud-module="context"]')).toHaveClass(/hud-module-active/)
  await page.screenshot({ path: 'test-results/visual/b8-material-v2-active.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => (window as any).closeBuilding())
  await expect(page.locator('[data-hud-module="context"]')).not.toHaveClass(/hud-module-active/)
})

test('large frames expose race ornaments and token-driven motion without intercepting input', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'ksi', motion: 'ksi' } }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  const popover = page.locator('#popover')
  const decoration = await popover.evaluate(element => ({
    events: getComputedStyle(element, '::after').pointerEvents,
    image: getComputedStyle(element, '::after').backgroundImage,
    timing: getComputedStyle(element).animationTimingFunction,
    duration: getComputedStyle(element).animationDuration,
  }))
  expect(decoration.events).toBe('none')
  expect(decoration.image).toContain('radial-gradient')
  expect(decoration.duration).toMatch(/^(320ms|0\.32s)$/)
  expect(decoration.timing).toBe('cubic-bezier(0.16, 0.84, 0.3, 1)')
  await expect(page.locator('[data-hud-module="context"]')).toHaveCSS('animation-name', 'b8-module-activate')
  await page.screenshot({ path: 'test-results/visual/b8-final-frame-ksi.png', fullPage: true, animations: 'disabled' })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await expect(popover).toHaveCSS('animation-name', 'none')
})

test('final appearance matrix covers independent race presets', async ({ page }) => {
  for (const race of ['human', 'ksi', 'morn', 'kovanye']) {
    await page.goto(prototype)
    await page.evaluate(raceId => (window as any).B8UI.apply({
      appearance: { frame: raceId, motion: raceId },
      paletteSettings: { space: raceId, planet: raceId },
    }), race)
    await expect(page.locator('html')).toHaveAttribute('data-palette', race)
    await expect(page.locator('html')).toHaveAttribute('data-hud-frame', race)
    await expect(page.locator('html')).toHaveAttribute('data-hud-motion', race)
    await page.screenshot({ path: `test-results/visual/b8-final-${race}-city.png`, fullPage: true, animations: 'disabled' })
    await page.evaluate(() => (window as any).enterSpace())
    await page.screenshot({ path: `test-results/visual/b8-final-${race}-space.png`, fullPage: true, animations: 'disabled' })
  }
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'ksi', motion: 'kovanye' },
    paletteSettings: { space: 'morn', planet: 'morn' },
  }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await page.screenshot({ path: 'test-results/visual/b8-final-mixed-active.png', fullPage: true, animations: 'disabled' })
  await page.evaluate(() => { (window as any).closeBuilding(); (window as any).openBuilding('settings') })
  await page.screenshot({ path: 'test-results/visual/b8-final-settings.png', fullPage: true, animations: 'disabled' })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { motion: 'off' } }))
  await expect(page.locator('#popover')).toHaveCSS('animation-name', 'none')
  await page.screenshot({ path: 'test-results/visual/b8-final-reduced.png', fullPage: true, animations: 'disabled' })
})


test('dock substrate fills all gaps with the selected race material', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'ksi' } }))
  const dock = page.locator('.city-bottom')
  await expect(dock).toHaveCSS('position', 'absolute')
  const ksi = await dock.evaluate(element => {
    const style = getComputedStyle(element)
    return { image: style.backgroundImage, shadow: style.boxShadow, radius: style.borderTopLeftRadius }
  })
  expect(ksi.image).not.toBe('none')
  expect(ksi.shadow).not.toBe('none')
  expect(ksi.radius).not.toBe('0px')
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'morn' } }))
  const morn = await dock.evaluate(element => getComputedStyle(element).backgroundImage)
  expect(morn).not.toBe(ksi.image)
  await page.evaluate(() => (window as any).enterSpace())
  expect(await dock.evaluate(element => getComputedStyle(element).backgroundImage)).toBe(morn)
  await expect(page.locator('.city-bottom > [data-hud-module]')).toHaveCount(3)
})


test('Kovanye keeps layered forged material without WebGL animation', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'off', raceAnimation: false },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).openBuilding('journal'))
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
  const material = await page.locator('#popover').evaluate(element => {
    const root = getComputedStyle(document.documentElement)
    const after = getComputedStyle(element, '::after')
    return {
      steel: root.getPropertyValue('--hud-steel-rgb').trim(),
      brass: root.getPropertyValue('--hud-brass-rgb').trim(),
      border: after.borderTopColor,
      shadow: after.boxShadow,
      events: after.pointerEvents,
    }
  })
  expect(material.steel).toBe('47 51 56')
  expect(material.brass).toBe('164 119 66')
  expect(material.border).not.toBe('rgba(0, 0, 0, 0)')
  expect(material.shadow).not.toBe('none')
  expect(material.events).toBe('none')
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-static-journal.png', fullPage: true })
})

test('Kovanye material remains usable in space and editor mode', async ({ page }) => {
  await page.goto(`${prototype}?race=kovanye`)
  await page.evaluate(() => (window as any).B8UI.apply({
    appearance: { frame: 'kovanye', motion: 'kovanye', raceAnimation: true },
    paletteSettings: { space: 'kovanye', planet: 'kovanye' },
  }))
  await page.evaluate(() => (window as any).enterSpace())
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-space.png', fullPage: true })
  await page.evaluate(() => (window as any).setB8EditorMode(true))
  await expect(page.locator('html')).toHaveAttribute('data-editor-mode', 'true')
  await page.screenshot({ path: 'test-results/visual/b8-kovanye-editor.png', fullPage: true })
  await page.evaluate(() => (window as any).setB8EditorMode(false))
})
