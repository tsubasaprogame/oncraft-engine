import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../data/demo'
import { EMPTY_SLOT_REASON } from '../state/combat'
import { CommandButton } from './CommandButton'
import { bindingRegistry, commandRegistry, requiredCommandIds } from './commands'
import type { CommandContext, CommandDefinition } from './commands'
import { panelRegistry } from './panels'
import { registryIds } from './registryIds'
import type { CommandBinding, LayoutItem } from './schema'

afterEach(cleanup)

const makeContext = (overrides: Partial<CommandContext> = {}): CommandContext => ({
  state: initialGameState,
  dispatch: vi.fn(),
  weaponsOpen: false,
  setWeaponsOpen: vi.fn(),
  setActiveSlot: vi.fn(),
  closeOverlay: vi.fn(),
  local: {},
  ...overrides,
})

const makeItem = (definitionId: string, binding?: CommandBinding): LayoutItem => ({
  id: `${definitionId}-1`,
  kind: 'command',
  definitionId,
  ...(binding ? { binding } : {}),
  parentId: null,
  x: 0,
  y: 0,
  width: 3,
  height: 1,
  zIndex: 1,
  hidden: false,
})

describe('command and binding registries', () => {
  it('registers every existing primary command exactly once', () => {
    expect(new Set(requiredCommandIds).size).toBe(requiredCommandIds.length)
    expect(Object.keys(commandRegistry).sort()).toEqual([...requiredCommandIds].sort())
    for (const id of requiredCommandIds) expect(commandRegistry[id]).toBeDefined()
  })

  it('generates the exact binding registry independently of empty default items', () => {
    const keys = new Set(bindingRegistry.map(({ definitionId, binding }) => `${definitionId}:${binding.kind}:${binding.id}`))
    const expectedKeys = new Set([
      ...initialGameState.commodities.map(({ id }) => `market.selectCommodity:commodity:${id}`),
      ...['all', 'weapon', 'scanner', 'engine'].map((id) => `equipment.selectCategory:category:${id}`),
      ...initialGameState.modules.map(({ id }) => `equipment.selectModule:module:${id}`),
      ...initialGameState.modules.map(({ id }) => `loadout.selectModule:module:${id}`),
      ...initialGameState.weapons.map(({ slotIndex }) => `space.weaponSlot:slot:${slotIndex}`),
      ...['weapon-1', 'weapon-2', 'weapon-3', 'weapon-4', 'weapon-5', 'scanner', 'engine']
        .map((id) => `loadout.selectSlot:slot:${id}`),
      ...['port', 'equipment', 'market', 'ship'].map((id) => `planet.mode:planetMode:${id}`),
      ...['spaceport', 'bar', 'archive'].map((id) => `planet.facility:facility:${id}`),
      ...['all', 'food', 'industrial', 'luxury', 'restricted'].map((id) => `market.selectCategory:category:${id}`),
      ...['buy', 'sell'].map((id) => `market.selectSide:marketSide:${id}`),
    ])
    expect(expectedKeys.size).toBe(54)
    expect(keys).toEqual(expectedKeys)
    expect(bindingRegistry).toHaveLength(expectedKeys.size)
    expect(registryIds.bindings).toEqual(expectedKeys)
  })

  it('assembles one strict registry allowlist from the real registries', () => {
    expect(registryIds.commands).toEqual(new Set(Object.keys(commandRegistry)))
    expect(registryIds.panels).toEqual(new Set(Object.keys(panelRegistry)))
    expect(registryIds.commandPanels).toEqual(Object.fromEntries(
      Object.values(commandRegistry).map((definition) => [definition.id, definition.compatiblePanels]),
    ))
    expect(registryIds.themes).toEqual(new Set(['tactical', 'minimal']))
    expect(registryIds.dynamicDefinitions).toEqual(new Set(bindingRegistry.map(({ definitionId }) => definitionId)))
  })

  it('preserves primary space actions and concrete unavailable reasons', () => {
    const dispatch = vi.fn()
    const context = makeContext({ dispatch })
    commandRegistry['space.map'].execute(context)
    commandRegistry['space.endTurn'].execute(context)
    expect(dispatch).toHaveBeenNthCalledWith(1, { type: 'overlay/open', overlay: 'map' })
    expect(dispatch).toHaveBeenNthCalledWith(2, { type: 'turn/end' })

    const noTarget = makeContext({ state: { ...initialGameState, selectedTargetId: null } })
    expect(commandRegistry['space.autopilot'].isEnabled(noTarget)).toBe(false)
    expect(commandRegistry['space.autopilot'].unavailableReason(noTarget)).toBe('Выберите объект текущей системы для автопилота')
    expect(commandRegistry['space.scan'].unavailableReason(noTarget)).toBe('Выберите объект для сканирования')
    expect(commandRegistry['space.communication'].unavailableReason(noTarget)).toBe('Выберите корабль для связи')

    const earthContext = makeContext()
    expect(commandRegistry['space.communication'].isEnabled(earthContext)).toBe(false)
    expect(commandRegistry['space.communication'].unavailableReason(earthContext)).toBe('Выберите корабль для связи')
    commandRegistry['space.autopilot'].execute(earthContext)
    expect(earthContext.dispatch).toHaveBeenCalledWith({ type: 'route/set', targetId: 'earth' })
  })

  it('toggles weapons and preserves weapon-slot selection including empty-slot feedback', () => {
    const setWeaponsOpen = vi.fn()
    const setActiveSlot = vi.fn()
    const dispatch = vi.fn()
    const context = makeContext({ setWeaponsOpen, setActiveSlot, dispatch })
    commandRegistry['space.weapons'].execute(context)
    expect(setWeaponsOpen).toHaveBeenCalledWith(true)

    commandRegistry['space.weaponSlot'].execute(context, { kind: 'slot', id: '2' })
    expect(setActiveSlot).toHaveBeenCalledWith(2)
    expect(setWeaponsOpen).toHaveBeenCalledWith(true)
    expect(dispatch).not.toHaveBeenCalled()

    commandRegistry['space.weaponSlot'].execute(context, { kind: 'slot', id: '4' })
    expect(dispatch).toHaveBeenCalledWith({ type: 'notice', message: EMPTY_SLOT_REASON })
  })

  it('dispatches every registered weapon assignment command with real target and active slot', () => {
    const dispatch = vi.fn()
    const context = makeContext({
      dispatch,
      activeSlot: 3,
      state: { ...initialGameState, selectedTargetId: 'pirate' },
    })
    commandRegistry['space.weaponAssignAll'].execute(context)
    commandRegistry['space.weaponAssignUnassigned'].execute(context)
    commandRegistry['space.weaponClear'].execute(context)
    commandRegistry['space.weaponClearAll'].execute(context)
    expect(dispatch.mock.calls.map(([action]) => action)).toEqual([
      { type: 'weapon/assignAll', targetId: 'pirate', onlyUnassigned: false },
      { type: 'weapon/assignAll', targetId: 'pirate', onlyUnassigned: true },
      { type: 'weapon/clear', slotIndex: 3 },
      { type: 'weapon/clearAll' },
    ])
  })

  it('uses validated dynamic bindings and component-local adapters', () => {
    const selectCommodity = vi.fn()
    const selectCategory = vi.fn()
    const selectModule = vi.fn()
    const selectSlot = vi.fn()
    const selectFacility = vi.fn()
    const selectSide = vi.fn()
    const setQuantity = vi.fn()
    const confirm = vi.fn()
    const context = makeContext({
      local: {
        selectCommodity,
        selectCategory,
        selectModule,
        selectSlot,
        selectFacility,
        selectSide,
        setQuantity,
        confirm,
        getMarketSelection: () => ({ commodityId: 'food', side: 'sell', quantity: 2, maxQuantity: 6, unavailableReason: null }),
        getEquipmentSelection: () => ({ moduleId: 'laser-mk3', unavailableReason: null }),
      },
    })

    commandRegistry['market.selectCommodity'].execute(context, { kind: 'commodity', id: 'food' })
    commandRegistry['market.selectCategory'].execute(context, { kind: 'category', id: 'food' })
    commandRegistry['market.selectSide'].execute(context, { kind: 'marketSide', id: 'buy' })
    commandRegistry['market.max'].execute(context)
    commandRegistry['market.confirm'].execute(context)
    commandRegistry['equipment.selectCategory'].execute(context, { kind: 'category', id: 'weapon' })
    commandRegistry['equipment.selectModule'].execute(context, { kind: 'module', id: 'laser-mk3' })
    commandRegistry['equipment.buy'].execute(context)
    commandRegistry['loadout.selectSlot'].execute(context, { kind: 'slot', id: 'engine' })
    commandRegistry['loadout.selectModule'].execute(context, { kind: 'module', id: 'engine-mk3' })
    commandRegistry['planet.facility'].execute(context, { kind: 'facility', id: 'archive' })

    expect(selectCommodity).toHaveBeenCalledWith('food', 'sell')
    expect(selectCategory).toHaveBeenCalledWith('food')
    expect(selectCategory).toHaveBeenCalledWith('weapon')
    expect(selectSide).toHaveBeenCalledWith('buy')
    expect(setQuantity).toHaveBeenCalledWith(6)
    expect(confirm).toHaveBeenCalledTimes(2)
    expect(selectModule).toHaveBeenCalledWith('laser-mk3')
    expect(selectModule).toHaveBeenCalledWith('engine-mk3')
    expect(selectSlot).toHaveBeenCalledWith('engine')
    expect(selectFacility).toHaveBeenCalledWith('archive')
  })

  it('rejects unknown and cross-family bindings in every dynamic command path', () => {
    const cases: ReadonlyArray<{
      id: keyof typeof commandRegistry
      valid: CommandBinding
      unknown: CommandBinding
      crossFamily?: CommandBinding
    }> = [
      { id: 'space.weaponSlot', valid: { kind: 'slot', id: '0' }, unknown: { kind: 'slot', id: '99' }, crossFamily: { kind: 'slot', id: 'weapon-1' } },
      { id: 'planet.mode', valid: { kind: 'planetMode', id: 'port' }, unknown: { kind: 'planetMode', id: 'unknown' } },
      { id: 'planet.facility', valid: { kind: 'facility', id: 'spaceport' }, unknown: { kind: 'facility', id: 'unknown' } },
      { id: 'equipment.selectCategory', valid: { kind: 'category', id: 'weapon' }, unknown: { kind: 'category', id: 'food' } },
      { id: 'equipment.selectModule', valid: { kind: 'module', id: 'laser-mk2' }, unknown: { kind: 'module', id: 'unknown' } },
      { id: 'loadout.selectSlot', valid: { kind: 'slot', id: 'weapon-1' }, unknown: { kind: 'slot', id: 'weapon-99' }, crossFamily: { kind: 'slot', id: '0' } },
      { id: 'loadout.selectModule', valid: { kind: 'module', id: 'laser-mk2' }, unknown: { kind: 'module', id: 'unknown' } },
      { id: 'market.selectCategory', valid: { kind: 'category', id: 'all' }, unknown: { kind: 'category', id: 'unknown' } },
      { id: 'market.selectCommodity', valid: { kind: 'commodity', id: 'food' }, unknown: { kind: 'commodity', id: 'unknown' } },
      { id: 'market.selectSide', valid: { kind: 'marketSide', id: 'buy' }, unknown: { kind: 'marketSide', id: 'unknown' } },
    ]

    for (const { id, valid, unknown, crossFamily } of cases) {
      const definition = commandRegistry[id]
      expect(definition.isEnabled(makeContext(), valid), `${id} accepts its canonical binding`).toBe(true)
      expect(definition.unavailableReason(makeContext(), valid)).toBeNull()

      for (const binding of [unknown, ...(crossFamily ? [crossFamily] : [])]) {
        const local = {
          selectCommodity: vi.fn(),
          selectCategory: vi.fn(),
          selectModule: vi.fn(),
          selectSlot: vi.fn(),
          selectFacility: vi.fn(),
          selectSide: vi.fn(),
        }
        const dispatch = vi.fn()
        const setWeaponsOpen = vi.fn()
        const setActiveSlot = vi.fn()
        const context = makeContext({ dispatch, setWeaponsOpen, setActiveSlot, local })

        definition.execute(context, binding)

        expect(definition.isEnabled(context, binding), `${id} rejects ${binding.kind}:${binding.id}`).toBe(false)
        expect(definition.unavailableReason(context, binding)).toBe('Неизвестная привязка кнопки')
        expect(dispatch).not.toHaveBeenCalled()
        expect(setWeaponsOpen).not.toHaveBeenCalled()
        expect(setActiveSlot).not.toHaveBeenCalled()
        for (const handler of Object.values(local)) expect(handler).not.toHaveBeenCalled()
      }
    }
  })
})

describe('CommandButton', () => {
  it('does not execute a game command while editing and selects only the item', async () => {
    const execute = vi.fn()
    const onSelect = vi.fn()
    const dispatch = vi.fn()
    const definition: CommandDefinition = {
      ...commandRegistry['space.map'],
      execute,
    }
    render(<CommandButton
      definition={definition}
      item={makeItem('space.map')}
      context={makeContext({ dispatch })}
      editing
      onSelect={onSelect}
    />)

    await userEvent.setup().click(screen.getByRole('button', { name: 'Карта M' }))
    expect(onSelect).toHaveBeenCalledWith('space.map-1')
    expect(execute).not.toHaveBeenCalled()
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('exposes descriptions, shortcuts, binding identity, and disabled reasons', async () => {
    const execute = vi.fn()
    const definition: CommandDefinition = { ...commandRegistry['space.map'], execute }
    const item = makeItem('space.map', { kind: 'commodity', id: 'food' })
    const context = makeContext()
    const { rerender } = render(<CommandButton definition={definition} item={item} context={context} editing={false} onSelect={vi.fn()} />)
    const button = screen.getByRole('button', { name: 'Карта M' })
    expect(button).toHaveAttribute('aria-description', definition.description)
    expect(button).toHaveAttribute('aria-keyshortcuts', 'M')
    expect(button).toHaveAttribute('data-binding-id', 'food')
    await userEvent.setup().click(button)
    expect(execute).toHaveBeenCalledWith(context, item.binding)

    const disabled = { ...definition, isEnabled: () => false, unavailableReason: () => 'Недоступно для проверки' }
    rerender(<CommandButton definition={disabled} item={item} context={context} editing={false} onSelect={vi.fn()} />)
    expect(button).toBeDisabled()
    expect(button).toHaveAttribute('aria-describedby', `${item.id}-reason`)
    expect(screen.getByText('Недоступно для проверки')).toHaveClass('sr-only')
  })

  it('exposes the registered weapon selection and concrete slot semantics', () => {
    const item = makeItem('space.weaponSlot', { kind: 'slot', id: '2' })
    render(<CommandButton
      definition={commandRegistry['space.weaponSlot']}
      item={item}
      context={makeContext({ activeSlot: 2 })}
      editing={false}
      onSelect={vi.fn()}
    />)
    const button = screen.getByRole('button', { name: /^Слот 3 Импульс/ })
    expect(button).toHaveAttribute('aria-pressed', 'true')
    expect(button).toHaveAccessibleName(/Урон 10 · Дальность 1600 км · Инициатива 10 · Тип: Энергетический · Цель: не назначена/)
    expect(button).toHaveClass('weapon-slot', 'active')
    expect(button.querySelector('strong')).toHaveTextContent('Импульс')
    expect(button.querySelector('.weapon-slot-stats')).toHaveTextContent('Урон 10 · Дальность 1600 км')
    expect(button.querySelector('.weapon-target')).toHaveTextContent('Цель: не назначена')
  })
})
