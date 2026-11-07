import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'

test('B8 inventory uses the available height and never invents transfer recipients', async ({ page }) => {
  await page.goto(`${prototype}?layout=8V&race=human`)

  for (const viewport of [{ width: 1440, height: 900 }, { width: 1280, height: 800 }]) {
    await page.setViewportSize(viewport)
    await page.locator('.utilities [data-utility="inventory"]').click()
    const panel = page.locator('#popover')
    await expect(panel).toHaveAttribute('data-panel-id', 'inventory')
    await expect(panel.locator('#inventory-transfer')).toBeVisible()
    await expect(panel.getByText('Нет подключённых игроков для обмена.')).toBeVisible()
    await expect(panel.getByLabel('Получатель', { exact: true })).toBeDisabled()
    await expect(panel.getByLabel('Предмет для передачи', { exact: true })).toBeDisabled()
    await expect(panel.getByRole('button', { name: 'Передать предметы' })).toBeDisabled()

    const dimensions = await page.evaluate(() => {
      const panel = document.querySelector('#popover')!
      const frame = document.querySelector('.frame')!
      return {
        panelHeight: panel.getBoundingClientRect().height,
        frameHeight: frame.getBoundingClientRect().height,
        scrollHeight: panel.scrollHeight,
        clientHeight: panel.clientHeight,
      }
    })
    expect(dimensions.panelHeight).toBeGreaterThanOrEqual(dimensions.frameHeight - 200)
    expect(dimensions.scrollHeight).toBeLessThanOrEqual(dimensions.clientHeight + 1)

    const inventoryBefore = await page.evaluate(() => JSON.stringify((window as any).shipInventory))
    await panel.getByRole('button', { name: 'Передать предметы' }).evaluate((button: HTMLButtonElement) => button.click())
    expect(await page.evaluate(() => JSON.stringify((window as any).shipInventory))).toBe(inventoryBefore)
    await page.locator('#popover > .close').click()
  }
})

test('quick cargo scrolls with arrows and full inventory returns to the ship', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(`${prototype}?layout=8V&race=human`)
  await page.locator('.utilities [data-utility="ship"]').click()

  const cargo = page.locator('#ship-cargo-items')
  await expect(cargo).toBeVisible()
  expect(await cargo.evaluate(element => element.scrollWidth)).toBeGreaterThan(await cargo.evaluate(element => element.clientWidth))
  await page.locator('[data-cargo-scroll="next"]').click()
  await expect.poll(() => cargo.evaluate(element => element.scrollLeft)).toBeGreaterThan(0)
  await page.screenshot({ path: 'test-results/visual/b8-quick-cargo.png', fullPage: true, animations: 'disabled' })
  await page.locator('[data-cargo-scroll="prev"]').click()
  await expect.poll(() => cargo.evaluate(element => element.scrollLeft)).toBe(0)

  await page.locator('[data-cargo-open]').click()
  await page.locator('[data-inventory-ship]').click()
  await expect(page.locator('#popover')).toHaveAttribute('data-panel-id', 'ship')
})

test('live inventory sends TRANSFER_ITEM through the render WebSocket without local deduction', async ({ page }) => {
  const sentCommands: Array<Record<string, unknown>> = []
  await page.routeWebSocket(/\/ws$/, (socket) => {
    socket.onMessage((message) => {
      sentCommands.push(JSON.parse(String(message)))
    })
    socket.send(JSON.stringify({ channel: 'status', status: 'connected' }))
    socket.send(JSON.stringify({
      channel: 'render',
      message: {
        schemaVersion: 1,
        type: 'SNAPSHOT',
        sequence: 1,
        tick: 1,
        systemId: 'sol',
        ships: [{
          id: 'player-1', player: true, position: { x: 0, y: 0 }, heading: 0, speed: 0,
          hullHp: 100, maxHullHp: 100, modelId: 'ranger_mk2', weapons: [], modules: [],
        }],
        bodies: [],
        jumpPoints: [],
        combat: null,
        location: { kind: 'SPACE', landableTargetIds: [], facilities: [] },
        interaction: {
          credits: 100,
          player: { playerId: 'player-1', name: 'Рейнджер', reputation: {} },
          market: null,
          inventory: [{ templateId: 'iron', count: 5 }],
          tradePartners: [{ playerId: 'player-2', name: 'Мира', reputation: {} }],
        },
      },
    }))
  })

  await page.goto('/?runtime=live')
  await expect(page.getByTestId('game-shell')).toHaveAttribute('data-runtime', 'live')
  await page.getByRole('button', { name: /^Инвентарь/ }).click()
  const inventory = page.getByTestId('inventory-panel')
  await inventory.getByLabel('Получатель', { exact: true }).selectOption('player-2')
  await inventory.getByLabel('Предмет для передачи', { exact: true }).selectOption('iron')
  await inventory.getByLabel('Количество для передачи', { exact: true }).fill('2')
  await inventory.getByRole('button', { name: 'Передать предметы' }).click()

  await expect.poll(() => sentCommands.length).toBe(1)
  expect(sentCommands[0]).toMatchObject({
    schemaVersion: 1,
    type: 'COMMAND',
    kind: 'TRANSFER_ITEM',
    targetId: 'player-2',
    choiceId: 'iron',
    quantity: 2,
  })
  await expect(inventory.locator('.inventory-slot').filter({ hasText: 'Iron' }).locator('b')).toHaveText('5')
})
