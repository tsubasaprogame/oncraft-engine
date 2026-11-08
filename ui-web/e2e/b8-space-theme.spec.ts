import { expect, test, type Page } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const ids = ['human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green']

async function colors(page: Page) {
  return page.evaluate(() => {
    const at = (selector: string) => document.querySelector(selector)!
    return {
      background: getComputedStyle(at('.space-art > rect:first-of-type')).fill,
      haze: getComputedStyle(at('#space-haze stop:first-child')).stopColor,
      metal: getComputedStyle(at('#flight-metal stop:first-child')).stopColor,
      earth: getComputedStyle(at('#earth-ocean stop:first-child')).stopColor,
      star: getComputedStyle(at('#space-stars circle:first-child')).fill,
    }
  })
}

test('selected palette recolors real space SVG but preserves Earth and stars', async ({ page }) => {
  await page.goto(prototype)
  const samples: Awaited<ReturnType<typeof colors>>[] = []
  for (const id of ids) {
    await page.evaluate(paletteId => {
      localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: paletteId, planet: 'auto' }))
    }, id)
    await page.reload()
    await page.evaluate(() => (window as any).eval('enterSpace()'))
    await expect(page.locator('html')).toHaveAttribute('data-palette', id)
    samples.push(await colors(page))
    await page.screenshot({ path: `test-results/visual/b8-space-${id}.png`, fullPage: true, animations: 'disabled' })
  }
  expect(new Set(samples.map(sample => sample.background)).size).toBe(ids.length)
  expect(new Set(samples.map(sample => sample.haze)).size).toBe(ids.length)
  expect(new Set(samples.map(sample => sample.metal)).size).toBe(ids.length)
  expect(samples[3].haze).not.toBe('rgb(41, 64, 55)')
  for (const sample of samples) {
    expect(sample.earth).toBe(samples[0].earth)
    expect(sample.star).toBe(samples[0].star)
  }
})
