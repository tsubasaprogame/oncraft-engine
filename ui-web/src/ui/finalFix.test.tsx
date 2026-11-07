import { cleanup, render } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { CommodityMarket } from '../components/planet/CommodityMarket'
import { EquipmentShop } from '../components/planet/EquipmentShop'
import { ShipLoadout } from '../components/planet/ShipLoadout'
import { initialGameState } from '../data/demo'
import { InterfaceTestHarness } from './testHarness'
import { commandRegistry } from './commands'
import { createDefaultInterfaceDocument } from './schema'

afterEach(cleanup)

const visibleDefaultItem = (id: string) => {
  const item = Object.values(createDefaultInterfaceDocument().screens)
    .flatMap((screen) => screen.items)
    .find((candidate) => candidate.id === id)
  expect(item, `missing default item ${id}`).toBeDefined()
  expect(item?.hidden, `${id} must replace its legacy control by default`).toBe(false)
}

describe('final configurable-command coverage', () => {
  it('makes every formerly duplicated control a visible registered default', () => {
    for (const id of [
      'planet-mode-equipment',
      'planet-facility-spaceport',
      'planet-primary',
      'planet-diagnostics',
      'planet-dialogue',
      'planet-archive',
      'planet-city-route',
      'planet-equipment-category-all',
      'planet-module-laser-mk2',
      'planet-loadout-slot-engine',
      'planet-loadout-module-laser-mk2',
      'planet-market-quantity-slider',
      'pilot-market-quantity-slider',
      'space-weapon-slot-0',
      'space-weapons-assign-all',
      'space-weapons-assign-unassigned',
      'space-weapons-clear',
      'space-weapons-clear-all',
      'map-close',
    ]) visibleDefaultItem(id)

    for (const id of [
      'equipment.selectCategory',
      'loadout.selectModule',
      'space.weaponAssignAll',
      'space.weaponAssignUnassigned',
      'space.weaponClear',
      'space.weaponClearAll',
    ]) expect(commandRegistry[id as keyof typeof commandRegistry], id).toBeDefined()
  })

  it('leaves no active legacy planet command beside registered commands', () => {
    const { container } = render(<InterfaceTestHarness screenId="planet" dispatch={vi.fn()} />)
    for (const selector of [
      '.planet-tabs button',
      '.facility-list button',
      '.port-equipment-link',
      '.facility-actions button',
      '.npc-panel button',
      '.local-quest button',
      '.planet-takeoff',
    ]) expect(container.querySelectorAll(selector), selector).toHaveLength(0)
  })

  it('leaves no active legacy shop, market, or loadout selectors', () => {
    const shop = render(<EquipmentShop state={initialGameState} dispatch={vi.fn()} externalCommands />)
    expect(shop.container.querySelectorAll('.equipment-filter-list button, .equipment-grid button')).toHaveLength(0)
    shop.unmount()

    const market = render(<CommodityMarket state={initialGameState} dispatch={vi.fn()} externalCommands />)
    expect(market.container.querySelectorAll('.commodity-category-tabs button, .commodity-quote, input[type="range"]')).toHaveLength(0)
    market.unmount()

    const loadout = render(<ShipLoadout state={initialGameState} dispatch={vi.fn()} externalCommands />)
    expect(loadout.container.querySelectorAll('.loadout-slot-list button, .cargo-module-list button')).toHaveLength(0)
  })

  it('leaves no active legacy weapon slot or assignment command', async () => {
    const user = userEvent.setup()
    const { container } = render(<InterfaceTestHarness screenId="space" dispatch={vi.fn()} />)
    await user.click(container.querySelector('[data-item-id="space-weapons-toggle"] button')!)
    expect(container.querySelectorAll('.weapon-slots button, .weapon-commands button')).toHaveLength(0)
  })
})
