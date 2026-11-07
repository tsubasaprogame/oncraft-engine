import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const panels = [
  'spaceport', 'equipment', 'market', 'bar', 'archive', 'residents',
  'news', 'search', 'ship', 'pilots', 'inventory', 'journal',
  'favorites', 'galaxy', 'settings',
]

test('every panel and canvas color source follows the selected lavender palette', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', error => errors.push(error.message))
  await page.addInitScript(() => {
    localStorage.setItem('oncraft.b8.palette.v1', JSON.stringify({ space: 'morn', planet: 'morn' }))
  })
  await page.goto(prototype)

  for (const id of panels) {
    await page.evaluate(panelId => (window as any).openBuilding(panelId), id)
    await expect(page.locator('#popover')).toBeVisible()
    await expect(page.locator('html')).toHaveAttribute('data-palette', 'morn')
    await expect(page.locator('#popover')).toHaveCSS('background-color', 'rgb(24, 23, 34)')
    await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', id)
  }

  const canvasColors = await page.evaluate(() => ({
    accent: (window as any).b8RgbToken('--accent-rgb'),
    panel: (window as any).b8RgbToken('--panel'),
    selectedFace: (window as any).b8CanvasColor('--accent-rgb', .48),
  }))
  expect(canvasColors.accent).toEqual([183, 183, 242])
  expect(canvasColors.panel).toEqual([24, 23, 34])
  expect(canvasColors.selectedFace).toBe('rgba(183,183,242,0.48)')
  expect(errors).toEqual([])
})

test('ship cargo strip searches and scrolls below the blueprint without panel scroll', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)

  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    await page.setViewportSize(viewport)
    await page.locator('.utilities [data-utility="ship"]').click()
    await expect(page.locator('[data-ship-cargo]')).toBeVisible()
    await expect(page.locator('.ship-inventory')).toHaveCount(0)
    await expect(page.locator('#ship-cargo-search')).toBeVisible()
    await expect(page.locator('[data-cargo-item]').first()).toHaveAttribute('title', /.+/)

    const sizes = await page.evaluate(() => {
      const panel = document.querySelector('#popover')!
      const cargo = document.querySelector('[data-ship-cargo]')!.getBoundingClientRect()
      const stage = document.querySelector('.blueprint-stage')!.getBoundingClientRect()
      const items = document.querySelector('.ship-cargo-items')!
      return {
        scrollHeight: panel.scrollHeight,
        clientHeight: panel.clientHeight,
        cargoBelowStage: cargo.top >= stage.bottom - 1,
        horizontalOverflow: items.scrollWidth > items.clientWidth,
      }
    })
    expect(sizes.scrollHeight).toBeLessThanOrEqual(sizes.clientHeight + 1)
    expect(sizes.cargoBelowStage).toBe(true)
    expect(sizes.horizontalOverflow).toBe(true)
    await page.locator('#ship-cargo-search').fill('Фонарь')
    await expect(page.locator('[data-cargo-item]')).toHaveCount(1)
    await expect(page.locator('[data-cargo-item="lantern"]')).toBeVisible()
    await page.locator('#ship-cargo-search').fill('')
    await expect(page.locator('[data-cargo-item]').count()).resolves.toBeGreaterThan(10)
    await page.locator('#popover > .close').click()
  }

  await page.locator('.utilities [data-utility="ship"]').click()
  await page.locator('[data-cargo-open]').click()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'inventory')
  await expect(page.locator('#system-place')).toHaveText('/ Трюм и хранилище')
})
