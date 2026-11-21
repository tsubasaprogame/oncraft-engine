import { expect, test } from '@playwright/test'

const prototypeUrl = '/prototypes/city-command-center-v8.html'

test.beforeEach(async ({ page }) => {
  await page.goto(prototypeUrl)
  await page.evaluate(() => openBuilding('equipment'))
})

test('B8 equipment shows fifteen large 3D cells in five columns without a comparison panel', async ({ page }) => {
  const cells = page.locator('.equipment-cell')
  await expect(cells).toHaveCount(15)
  await expect(page.locator('.equipment-3d')).toHaveCount(15)
  await expect(page.locator('#equipment-comparison')).toHaveCount(0)

  const grid = page.locator('.equipment-grid')
  const columns = await grid.evaluate((element) => getComputedStyle(element).gridTemplateColumns.split(' ').length)
  const rows = await grid.evaluate((element) => getComputedStyle(element).gridTemplateRows.split(' ').length)
  expect(columns).toBe(5)
  expect(rows).toBe(3)

  const firstCanvas = await page.locator('.equipment-3d').first().boundingBox()
  expect(firstCanvas).not.toBeNull()
  expect(firstCanvas!.width).toBeGreaterThanOrEqual(140)
  expect(firstCanvas!.height).toBeGreaterThanOrEqual(100)
})

test('B8 equipment reveals details only while hovering a module', async ({ page }) => {
  const tooltip = page.locator('#equipment-tooltip')
  await expect(tooltip).toBeHidden()
  await page.locator('.equipment-cell[data-module-id="eq-3"]').hover()
  await expect(tooltip).toBeVisible()
  await expect(tooltip).toHaveAttribute('data-module-id', 'eq-3')
  await expect(tooltip).toContainText('Ракетный блок')
  await expect(tooltip).toContainText('Урон 15')
  await expect(tooltip).toContainText('дальность 340')
  await expect(tooltip).toContainText('размер 23')
  await expect(tooltip).toContainText('1 725 ₡')
  await expect(tooltip).toContainText('Подходит любому кораблю')
  await page.locator('.compact-close').hover()
  await expect(tooltip).toBeHidden()
})

test('B8 equipment asks for purchase confirmation and supports both answers', async ({ page }) => {
  const dialog = page.locator('#purchase-confirmation')
  const cells = page.locator('.equipment-cell')
  for (let index = 0; index < 15; index += 1) {
    await cells.nth(index).click()
    await expect(dialog).toBeVisible()
    await expect(dialog).toHaveAttribute('data-module-id', `eq-${index}`)
    await expect(dialog).toContainText('Вы хотите купить?')
    await expect(page.getByRole('button', { name: 'Да', exact: true })).toBeEnabled()
    await page.getByRole('button', { name: 'Нет', exact: true }).click()
    await expect(dialog).toBeHidden()
  }

  await cells.first().click()
  await page.getByRole('button', { name: 'Да', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.locator('#toast')).toContainText('Импульсный лазер')
})

test('B8 equipment marks modules red only when credits are insufficient', async ({ page }) => {
  await expect(page.locator('.equipment-cell.incompatible')).toHaveCount(0)
  await expect(page.locator('.equipment-cell.unaffordable')).toHaveCount(0)

  await page.evaluate(() => {
    portState.credits = 900
    openBuilding('equipment')
  })
  const affordable = page.locator('.equipment-cell[data-module-id="eq-0"]')
  const unaffordable = page.locator('.equipment-cell[data-module-id="eq-1"]')
  await expect(affordable).not.toHaveClass(/unaffordable/)
  await expect(unaffordable).toHaveClass(/unaffordable/)

  await unaffordable.hover()
  await expect(page.locator('#equipment-tooltip')).toContainText('Недостаточно средств')
  await unaffordable.click()
  await expect(page.locator('#purchase-confirmation')).toContainText('Не хватает 275 ₡')
  await expect(page.getByRole('button', { name: 'Да', exact: true })).toBeDisabled()
})

test('B8 journal opens from navigation and keyboard with collapsible categories', async ({ page }) => {
  await page.locator('[data-utility="journal"]').click()
  await expect(page.locator('#popover h2')).toHaveText('Журнал заданий')
  await expect(page.locator('.journal-category[data-category]')).toHaveCount(4)
  await expect(page.locator('#journal-detail')).toHaveAttribute('data-quest-id', 'quiet-channel')
  await expect(page.locator('#journal-detail')).toContainText('Тихий канал')

  await page.locator('.journal-category[data-category="main"]').click()
  await expect(page.locator('.journal-quest[data-quest-id="quiet-channel"]')).toBeHidden()
  await page.locator('.journal-category[data-category="main"]').click()
  await expect(page.locator('.journal-quest[data-quest-id="quiet-channel"]')).toBeVisible()

  await page.keyboard.press('Escape')
  await page.keyboard.press('j')
  await expect(page.locator('#popover h2')).toHaveText('Журнал заданий')
})

test('B8 journal selects branches without changing the window geometry', async ({ page }) => {
  await page.evaluate(() => openBuilding('journal'))
  const before = await page.locator('#popover').evaluate((element: HTMLElement) => ({
    width: element.offsetWidth,
    height: element.offsetHeight,
  }))

  await page.locator('.journal-quest[data-quest-id="vega-signal"]').click()
  await expect(page.locator('#journal-detail')).toHaveAttribute('data-quest-id', 'vega-signal')
  await expect(page.locator('#journal-detail')).toContainText('Сигнал над Вегой')
  await expect(page.locator('#journal-detail')).toContainText('Прибыть в систему Вега')

  const after = await page.locator('#popover').evaluate((element: HTMLElement) => ({
    width: element.offsetWidth,
    height: element.offsetHeight,
  }))
  expect(after).toEqual(before)
})

test('B8 journal tracks one quest and hides completed quests without actions', async ({ page }) => {
  await page.evaluate(() => openBuilding('journal'))
  await expect(page.locator('.journal-quest[data-tracked="true"]')).toHaveCount(1)
  await expect(page.locator('.journal-quest[data-quest-id="quiet-channel"]')).toHaveAttribute('data-tracked', 'true')

  await page.locator('.journal-quest[data-quest-id="vega-signal"]').click()
  await page.locator('#journal-track').click()
  await expect(page.locator('.journal-quest[data-tracked="true"]')).toHaveCount(1)
  await expect(page.locator('.journal-quest[data-quest-id="vega-signal"]')).toHaveAttribute('data-tracked', 'true')
  await expect(page.locator('.journal-quest[data-quest-id="quiet-channel"]')).toHaveAttribute('data-tracked', 'false')

  await page.locator('.journal-quest[data-quest-id="first-contract"]').click()
  await expect(page.locator('#journal-track')).toHaveCount(0)
  await expect(page.locator('#journal-target')).toHaveCount(0)
  await page.locator('#journal-completed-toggle').click()
  await expect(page.locator('.journal-category[data-category="done"]')).toHaveCount(0)
  await expect(page.locator('.journal-quest[data-quest-id="first-contract"]')).toHaveCount(0)
  await expect(page.locator('#journal-detail')).toHaveAttribute('data-quest-id', 'quiet-channel')
  await page.locator('#journal-completed-toggle').click()
  await expect(page.locator('.journal-quest[data-quest-id="first-contract"]')).toBeVisible()
})

test('B8 journal opens galaxy and local building targets', async ({ page }) => {
  await page.evaluate(() => openBuilding('journal'))
  await page.locator('.journal-quest[data-quest-id="vega-signal"]').click()
  await page.locator('#journal-target').click()
  await expect(page.locator('#popover h2')).toHaveText('Галактическая карта')
  await expect(page.locator('.star-node.selected')).toHaveAttribute('data-system', 'vega')
  expect(await page.evaluate(() => selectedSystem)).toBe('vega')

  await page.evaluate(() => openBuilding('journal'))
  await page.locator('.journal-quest[data-quest-id="quiet-channel"]').click()
  await page.locator('#journal-target').click()
  await expect(page.locator('#popover h2')).toHaveText('Правительство')
  await expect(page.locator('.building.active')).toHaveAttribute('data-building', 'archive')
})

test('B8 galaxy animates between projections and preserves the selected system', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
  })
  const stage = page.locator('#galaxy-stage')
  await page.locator('[data-galaxy-mode="3d"]').click()
  await expect(stage).toHaveAttribute('data-mode', '3d')
  await expect(stage).toHaveAttribute('data-transition', 'true')
  await expect(stage).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  await expect(page.locator('#galaxy-canvas')).toBeVisible()
  await expect(page.locator('.galaxy-mode-caption')).toHaveText('Перспектива / свободная орбита')
  expect(await page.evaluate(() => selectedSystem)).toBe('vega')

  const point = await page.evaluate(() => galaxyHitPoints.find((candidate) => candidate.id === 'rigel'))
  const box = await page.locator('#galaxy-canvas').boundingBox()
  const canvas = await page.locator('#galaxy-canvas').evaluate((element) => ({
    width: (element as HTMLCanvasElement).width,
    height: (element as HTMLCanvasElement).height,
  }))
  if (!point || !box) throw new Error('3D projection has no clickable Rigel node')
  await page.mouse.click(box.x + point.x * box.width / canvas.width, box.y + point.y * box.height / canvas.height)
  expect(await page.evaluate(() => selectedSystem)).toBe('rigel')
  await expect(page.locator('#system-name')).toHaveText('Ригель')

  await page.locator('[data-galaxy-mode="2d"]').click()
  await expect(stage).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  await expect(page.locator('.galaxy-map')).toBeVisible()
  expect(await page.evaluate(() => selectedSystem)).toBe('rigel')
  await expect(page.locator('.star-node.selected')).toHaveAttribute('data-system', 'rigel')
})

test('B8 galaxy rotates with the right mouse button without changing selection', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
    toggleGalaxyView('3d')
  })
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  const before = await page.evaluate(() => ({ ...galaxyRotation }))
  const box = await page.locator('#galaxy-canvas').boundingBox()
  if (!box) throw new Error('3D canvas is not visible')
  await page.mouse.move(box.x + box.width * 0.5, box.y + box.height * 0.5)
  await page.mouse.down({ button: 'right' })
  await page.mouse.move(box.x + box.width * 0.5 + 95, box.y + box.height * 0.5 + 30, { steps: 6 })
  await page.mouse.up({ button: 'right' })
  const after = await page.evaluate(() => ({ ...galaxyRotation }))
  expect(after.yaw).not.toBe(before.yaw)
  expect(after.pitch).not.toBe(before.pitch)
  expect(await page.evaluate(() => selectedSystem)).toBe('vega')
})

test('B8 galaxy shows the tracked mission target and system quest tooltip', async ({ page }) => {
  await page.evaluate(() => {
    toggleJournalTracking('vega-signal')
    openBuilding('galaxy')
  })
  const marker2d = page.locator('.galaxy-mission-marker[data-system="vega"]')
  await expect(marker2d).toBeVisible()
  await expect(marker2d).toHaveAttribute('data-quest-id', 'vega-signal')
  await marker2d.hover()
  await expect(page.locator('#galaxy-mission-tooltip')).toBeVisible()
  await expect(page.locator('#galaxy-mission-tooltip')).toContainText('Сигнал над Вегой')
  await expect(page.locator('#galaxy-mission-tooltip')).toContainText('Сопровождение до Веги')

  await page.evaluate(() => toggleGalaxyView('3d'))
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  const marker3d = page.locator('.galaxy-mission-marker[data-system="vega"]')
  await expect(marker3d).toBeVisible()
  await marker3d.hover()
  await expect(page.locator('#galaxy-mission-tooltip')).toContainText('Миссии · Вега')
  await expect(page.locator('#galaxy-mission-tooltip')).toContainText('◆ Сигнал над Вегой')
})

test('B8 galaxy morphs actual star positions smoothly in both directions', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
  })
  await page.waitForFunction(() => galaxyFlatCamera.x === 68 && galaxyFlatCamera.y === 31)
  const flat = await page.evaluate(() => {
    const canvas = document.getElementById('galaxy-canvas') as HTMLCanvasElement
    const system = galaxySystems.find((candidate) => candidate.systemId === 'rigel')!
    return {
      x: (system.mapX - galaxyFlatCamera.x) / 100 * canvas.width + canvas.width / 2,
      y: (system.mapY - galaxyFlatCamera.y) / 100 * canvas.height + canvas.height / 2,
    }
  })

  await page.locator('[data-galaxy-mode="3d"]').click()
  await page.waitForFunction(() => galaxyMorphProgress > 0.25 && galaxyMorphProgress < 0.75)
  const entering = await page.evaluate(() => galaxyHitPoints.find((point) => point.id === 'rigel'))
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  const perspective = await page.evaluate(() => galaxyHitPoints.find((point) => point.id === 'rigel'))
  expect(Math.hypot(entering!.x - perspective!.x, entering!.y - perspective!.y)).toBeGreaterThan(20)

  await page.locator('[data-galaxy-mode="2d"]').click()
  await page.waitForFunction(() => galaxyMorphProgress > 0.25 && galaxyMorphProgress < 0.75)
  const leaving = await page.evaluate(() => galaxyHitPoints.find((point) => point.id === 'rigel'))
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  const returned = await page.evaluate(() => galaxyHitPoints.find((point) => point.id === 'rigel'))
  expect(Math.hypot(leaving!.x - returned!.x, leaving!.y - returned!.y)).toBeGreaterThan(20)
  expect(Math.hypot(returned!.x - flat.x, returned!.y - flat.y)).toBeLessThan(1)
})

test('B8 galaxy flies to the selected star and animates a persistent route', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
    toggleGalaxyView('3d')
  })
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  const point = await page.evaluate(() => galaxyHitPoints.find((candidate) => candidate.id === 'rigel'))
  const box = await page.locator('#galaxy-canvas').boundingBox()
  const canvas = await page.locator('#galaxy-canvas').evaluate((element) => ({
    width: (element as HTMLCanvasElement).width,
    height: (element as HTMLCanvasElement).height,
  }))
  if (!point || !box) throw new Error('3D projection has no clickable Rigel node')
  await page.mouse.click(box.x + point.x * box.width / canvas.width, box.y + point.y * box.height / canvas.height)
  await page.waitForFunction(() => Math.abs(galaxyCamera.x + 140) < 1 && Math.abs(galaxyCamera.y + 90) < 1 && Math.abs(galaxyCamera.z - 180) < 1)
  expect(await page.evaluate(() => selectedSystem)).toBe('rigel')

  await page.locator('#galaxy-route').click()
  expect(await page.evaluate(() => galaxyRoute.target)).toBe('rigel')
  expect(await page.evaluate(() => galaxyRoute.building)).toBe(true)
  await page.waitForFunction(() => galaxyRoute.progress === 1 && !galaxyRoute.building)
  await expect(page.locator('#galaxy-route')).toHaveText('Маршрут построен ✓')

  await page.locator('[data-galaxy-mode="2d"]').click()
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  expect(await page.evaluate(() => galaxyRoute.target)).toBe('rigel')
  expect(await page.evaluate(() => galaxyRoute.progress)).toBe(1)
  await expect(page.locator('#galaxy-route-line')).toBeVisible()
  await expect(page.locator('#galaxy-route-line')).toHaveCSS('opacity', '1')
})


test('B8 galaxy pans in 2D and resumes the same camera flight in 3D', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
  })
  await page.waitForFunction(() => galaxyCamera.x === 90 && galaxyFlatCamera.x === 68 && galaxyFlatCamera.y === 31)
  const stage = await page.locator('#galaxy-stage').boundingBox()
  const star = await page.locator('.star-node[data-system="vega"]').boundingBox()
  if (!stage || !star) throw new Error('2D galaxy geometry is unavailable')
  expect(Math.abs(star.x + star.width / 2 - (stage.x + stage.width / 2))).toBeLessThan(2)
  expect(Math.abs(star.y + star.height / 2 - (stage.y + stage.height / 2))).toBeLessThan(2)

  await page.evaluate(() => {
    selectSystem('morn')
    toggleGalaxyView('3d')
  })
  await expect(page.locator('#galaxy-stage')).toHaveAttribute('data-transition', 'false', { timeout: 4000 })
  await page.waitForFunction(() => Math.abs(galaxyCamera.x - 130) < 1 && Math.abs(galaxyCamera.y - 80) < 1 && Math.abs(galaxyCamera.z + 60) < 1)
  expect(await page.evaluate(() => selectedSystem)).toBe('morn')
})

test('B8 galaxy routes through intermediate systems and confirms the hyperjump', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('morn')
    buildGalaxyRoute()
  })
  await page.waitForFunction(() => galaxyRoute.progress === 1 && !galaxyRoute.building)
  expect(await page.evaluate(() => galaxyRoute.nodes)).toEqual(['sol', 'vega', 'morn'])
  await expect(page.locator('#galaxy-route-nodes [data-node-id="vega"]')).toBeVisible()
  await page.locator('#galaxy-jump').click()
  await expect(page.locator('#jump-confirmation')).toBeVisible()
  await expect(page.locator('#jump-confirmation')).toContainText('Сол → Вега → Морн')
  await page.locator('#jump-no').click()
  await expect(page.locator('#jump-confirmation')).toBeHidden()
  expect(await page.evaluate(() => galaxyRoute.progress)).toBe(1)

  await page.locator('#galaxy-jump').click()
  await page.locator('#jump-confirm').click()
  await expect(page.locator('#jump-confirmation')).toBeHidden()
  await expect(page.locator('#toast')).toContainText('Макет гиперпрыжка: Сол → Вега → Морн')
})

test('B8 radial menu opens minimal static settings', async ({ page }) => {
  await page.keyboard.press('Escape')
  await page.keyboard.press('Escape')
  await expect(page.locator('#radial-menu')).toBeVisible()
  await page.locator('[data-radial-action="settings"]').click()
  await expect(page.locator('#radial-menu')).toBeHidden()
  await expect(page.locator('#settings-panel')).toBeVisible()
  await expect(page.locator('[data-settings-tab]')).toHaveCount(4)

  await page.locator('[data-settings-tab="editor"]').click()
  await expect(page.locator('#settings-editor [data-setting="editor-mode"]')).toHaveCount(1)
  await page.locator('[data-settings-tab="general"]').click()
  await expect(page.locator('#settings-general')).toBeVisible()
  await expect(page.locator('#settings-general [data-setting]')).toHaveCount(6)
  await expect(page.locator('#settings-general [data-setting="race-animation"]')).toHaveCount(1)
  await expect(page.locator('#settings-general [data-appearance]')).toHaveCount(2)
  await page.locator('[data-settings-tab="graphics"]').click()
  await expect(page.locator('#settings-graphics [data-setting]')).toHaveCount(5)
  await page.locator('[data-settings-tab="audio"]').click()
  await expect(page.locator('#settings-audio [data-setting]')).toHaveCount(3)
  await expect(page.locator('#settings-audio input[type="range"]')).toHaveCount(3)
})


test('B8 places a styled menu launcher at bottom left and removes duplicated city copy', async ({ page }) => {
  await expect(page.locator('.city-caption')).toHaveCount(0)
  const launcher = page.locator('.location-status [data-menu-launcher]')
  await expect(launcher).toBeVisible()
  await expect(launcher).toContainText('Меню')
  await expect(page.locator('.location-status')).not.toContainText('Заводной')
  await launcher.click()
  await expect(page.locator('#radial-menu')).toBeVisible()
})

test('B8 projection switch never crossfades the flat DOM map over the morphing canvas', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('vega')
  })
  await page.waitForFunction(() => galaxyFlatCamera.x === 68 && galaxyFlatCamera.y === 31)
  const samples = await page.evaluate(async () => {
    const frames: Array<{ map: string; canvas: string; morph: number }> = []
    toggleGalaxyView('3d')
    for (let index = 0; index < 10; index += 1) {
      await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()))
      frames.push({
        map: getComputedStyle(document.querySelector('.galaxy-map')!).opacity,
        canvas: getComputedStyle(document.getElementById('galaxy-canvas')!).opacity,
        morph: galaxyMorphProgress,
      })
    }
    return frames
  })
  for (const frame of samples) {
    expect(frame.map).toBe('0')
    expect(frame.canvas).toBe('1')
  }
  for (let index = 1; index < samples.length; index += 1) {
    expect(samples[index]!.morph).toBeGreaterThanOrEqual(samples[index - 1]!.morph)
  }
})

test('B8 shows fuel and jump counts for every route segment', async ({ page }) => {
  await page.evaluate(() => {
    openBuilding('galaxy')
    selectSystem('morn')
    buildGalaxyRoute()
  })
  await page.waitForFunction(() => galaxyRoute.progress === 1 && !galaxyRoute.building)
  expect(await page.evaluate(() => galaxyRoute.segments.length)).toBe(2)
  expect(await page.evaluate(() => galaxyRoute.segments.every((segment) => segment.fuel > 0 && segment.jumps === 1))).toBe(true)
  const segments = page.locator('#galaxy-route-segments .galaxy-route-segment')
  await expect(segments).toHaveCount(2)
  await expect(segments.nth(0)).toContainText('Сол → Вега')
  await expect(segments.nth(0)).toContainText('1 прыжок')
  await expect(segments.nth(0)).toContainText('⛽')
  await expect(segments.nth(1)).toContainText('Вега → Морн')
  await expect(page.locator('#galaxy-route-total')).toContainText('2 перехода')
  await expect(page.locator('#galaxy-route-total')).toContainText('⛽')
})
