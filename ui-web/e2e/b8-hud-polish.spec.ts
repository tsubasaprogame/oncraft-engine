import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('location stays visible throughout the panel close transition', async ({ page }) => {
  await page.goto(prototype)
  await page.evaluate(() => (window as any).openBuilding('bar'))
  await expect(page.locator('#popover')).toBeVisible()

  const duringClose = await page.evaluate(() => {
    (window as any).closeBuilding()
    return {
      closing: document.querySelector('#popover')!.classList.contains('hud-closing'),
      visibility: getComputedStyle(document.querySelector('.system')!).visibility,
    }
  })
  expect(duringClose.closing).toBe(true)
  expect(duringClose.visibility).toBe('visible')

  await expect(page.locator('#popover')).toBeHidden()
  await expect(page.locator('.system')).toBeVisible()
  await expect(page.locator('.system strong')).toHaveText('Земля')
})

test('context action uses a readable label and a separate directional icon', async ({ page }) => {
  await page.goto(prototype)
  const action = page.locator('#context-action')
  const label = action.locator('.context-action-label')
  const icon = action.locator('.context-action-icon')

  await expect(label).toHaveText('На орбиту')
  await expect(icon).toHaveText('↑')
  await expect(icon).toHaveAttribute('aria-hidden', 'true')
  const styles = await action.evaluate(element => ({
    border: getComputedStyle(element).borderTopStyle,
    background: getComputedStyle(element).backgroundImage,
    labelColor: getComputedStyle(element.querySelector('.context-action-label')!).color,
    turnColor: getComputedStyle(document.querySelector('#turn-action')!).color,
  }))
  expect(styles.border).toBe('solid')
  expect(styles.background).not.toBe('none')
  expect(styles.labelColor).toBe(styles.turnColor)
  await page.locator('.city-bottom').screenshot({ path: 'test-results/visual/b8-context-action-polish.png', animations: 'disabled' })

  await action.click()
  await expect(label).toHaveText('К Земле')
  await expect(icon).toHaveText('↓')
  await expect(action).toHaveText('К Земле ↓')
})
