import { expect, test } from '@playwright/test'

test('space HUD stays clear and utility actions remain usable at 800px', async ({ page }) => {
  await page.setViewportSize({ width: 800, height: 700 })
  await page.goto('/?hud=react')

  await expect(page.getByRole('group', { name: 'Объекты тактической сцены' })).toBeVisible()
  await expect(page.getByText('Starter Ship')).toHaveCount(0)
  await expect(page.getByText('LIVE · игровой мир')).toHaveCount(0)
  await expect(page.getByText('Свободный полёт')).toHaveCount(0)
  await expect(page.getByText('Скорость')).toHaveCount(0)
  await expect(page.locator('.ship-avatar')).toHaveCount(0)

  const navigation = page.getByRole('navigation', { name: 'Основные разделы' })
  await expect(navigation).toHaveCSS('overflow-x', 'auto')
  await expect(navigation.getByRole('button', { name: 'Открыть меню игры' })).toBeVisible()
  await page.screenshot({ path: 'test-results/visual/space-hud-cleanup-800.png', fullPage: true, animations: 'disabled' })

  const endTurn = navigation.getByRole('button', { name: 'Завершить ход Space' })
  await endTurn.scrollIntoViewIfNeeded()
  await endTurn.click()
  await expect(page.getByText('Ход 13', { exact: true })).toBeVisible()
  await expect(endTurn).toHaveCount(1)

  await page.keyboard.press('Space')
  await expect(page.getByText('Ход 14', { exact: true })).toBeVisible()
})
