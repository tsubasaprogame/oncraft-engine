import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('hot apply updates text and mode settings without closing settings or changing mode', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await page.locator('[data-menu-launcher]').click()
  await page.locator('[data-radial-action="settings"]').click()
  const state = await page.evaluate(() => {
    const before = (window as any).eval('viewMode')
    const result = (window as any).B8UI.apply({
      text: { space: { courseHint: 'Новый порядок управления' } },
      modes: { space: { enterDurationMs: 420 }, city: { dockGap: 9 } },
    })
    return { before, after: (window as any).eval('viewMode'), inherited: result.config.modes.bar.socialDialogueHeight }
  })
  expect(state).toEqual({ before: 'space', after: 'space', inherited: 190 })
  expect(await page.evaluate(() => (window as any).B8UI.get().config.text.space.courseHint)).toBe('Новый порядок управления')
  await expect(page.locator('.space-hint')).toBeHidden()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'settings')
  await expect(page.locator('#popover')).toBeVisible()
  const tokens = await page.evaluate(() => ({
    duration: document.documentElement.style.getPropertyValue('--b8-space-enter-duration'),
    dock: document.documentElement.style.getPropertyValue('--b8-city-dock-gap'),
  }))
  expect(tokens).toEqual({ duration: '420ms', dock: '9px' })
})

test('JSON round trip persists and invalid import leaves the open scene unchanged', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  const exported = await page.evaluate(() => {
    ;(window as any).B8UI.apply({ text: { space: { courseHint: 'Переносимый текст' } }, paletteSettings: { space: 'morn', planet: 'ksi' } })
    return (window as any).B8UI.exportSettings()
  })
  await page.evaluate(() => (window as any).B8UI.reset())
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('ЛКМ по пространству или объекту — проложить курс.')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  const before = await page.evaluate(() => (window as any).B8UI.exportSettings())
  const error = await page.evaluate(() => {
    try {
      ;(window as any).B8UI.importSettings('{"version":1,"overrides":{"text":{"space":{"courseHint":"Не применить"}},"modes":{"broken":{}}},"paletteSettings":{"space":"auto","planet":"auto"}}')
      return ''
    } catch (error) { return String(error) }
  })
  expect(error).toContain('Error')
  expect(await page.evaluate(() => (window as any).B8UI.exportSettings())).toBe(before)
  await page.evaluate(json => (window as any).B8UI.importSettings(json), exported)
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('Переносимый текст')
  await page.reload()
  await page.evaluate(() => (window as any).eval('enterSpace()'))
  await expect(page.locator('[data-ui-text="space.courseHint"]')).toHaveText('Переносимый текст')
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
})

test('frame motion and palette change independently and survive reload', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { frame: 'ksi', motion: 'kovanye' }, paletteSettings: { space: 'morn', planet: 'morn' } }))
  await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
  await expect(page.locator('html')).toHaveAttribute('data-hud-frame', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-hud-motion', 'kovanye')
  expect(await page.evaluate(() => document.documentElement.style.getPropertyValue('--b8-motion-panel'))).toBe('150ms')
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-hud-frame', 'ksi')
  await expect(page.locator('html')).toHaveAttribute('data-hud-motion', 'kovanye')
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-appearance="frame"]')).toHaveValue('ksi')
  await expect(page.locator('[data-appearance="frame"]')).toBeInViewport()
  await expect(page.locator('[data-appearance="motion"]')).toHaveValue('kovanye')
  await expect(page.locator('[data-appearance="motion"]')).toBeInViewport()
  await page.locator('[data-appearance="motion"]').selectOption('off')
  await expect(page.locator('html')).toHaveAttribute('data-reduced-motion', 'true')
  await page.evaluate(() => (window as any).closeBuilding())
  await expect(page.locator('#popover')).toBeHidden()
})

test('general settings scroll to the last option on desktop and mobile', async ({ page }) => {
  for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport)
    await page.goto(prototype)
    await page.evaluate(() => (window as any).openBuilding('settings'))
    const section = page.locator('#settings-general')
    await expect(section).toBeVisible()
    expect(await section.evaluate(element => element.scrollHeight > element.clientHeight)).toBe(true)
    await section.hover()
    await page.mouse.wheel(0, 700)
    await expect.poll(() => section.evaluate(element => element.scrollTop)).toBeGreaterThan(0)
    await expect(page.locator('[data-setting="reduced-motion"]')).toBeInViewport()
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  }
})


test('race animation setting survives reload and disables the layer', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).B8UI.apply({ appearance: { raceAnimation: true } }))
  await page.reload()
  await page.evaluate(() => (window as any).openBuilding('settings'))
  await expect(page.locator('[data-setting="race-animation"] input')).toBeChecked()
  await page.locator('[data-setting="race-animation"] input').uncheck()
  await expect(page.locator('.b8-race-animation-canvas')).toHaveCount(0)
})
