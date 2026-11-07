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
