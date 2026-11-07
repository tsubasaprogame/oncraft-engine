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
