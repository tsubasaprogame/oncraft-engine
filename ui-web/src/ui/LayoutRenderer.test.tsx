import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactNode } from 'react'
import type { Layout as RglLayout, LayoutItem as RglItem } from 'react-grid-layout'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../data/demo'
import { InterfaceTestHarness } from './testHarness'
import { bindingRegistry, commandRegistry, requiredCommandIds } from './commands'
import { useInterface } from './InterfaceContext'
import { LayoutRenderer } from './LayoutRenderer'
import { registryIds } from './registryIds'
import { createDefaultInterfaceDocument, validateInterfaceDocument } from './schema'

interface GridCapture {
  layout: RglLayout
  children?: ReactNode
  onDragStop: (layout: RglLayout, oldItem: RglItem | null, newItem: RglItem | null, placeholder: RglItem | null, event: Event) => void
  onResizeStop: (layout: RglLayout, oldItem: RglItem | null, newItem: RglItem | null, placeholder: RglItem | null, event: Event) => void
}

const grids = vi.hoisted(() => ({ current: [] as GridCapture[] }))
vi.mock('react-grid-layout', () => ({
  default: (props: GridCapture) => {
    grids.current.push(props)
    return <div>{props.children}</div>
  },
}))

const gridContaining = (itemId: string) => {
  const grid = [...grids.current].reverse().find((candidate) => candidate.layout.some((item) => item.i === itemId))
  if (!grid) throw new Error(`No grid contains ${itemId}`)
  return grid
}

const screenItems = (screenId = 'space') => JSON.parse(
  screen.getByTestId(`layout-${screenId}`).getAttribute('data-layout') ?? '{}',
).items as Array<{ id: string; parentId: string | null; x: number; y: number; width: number; height: number }>

function UndoLayout() {
  const { dispatch } = useInterface()
  return <button type="button" onClick={() => dispatch({ type: 'history/undo' })}>Отменить раскладку</button>
}

// The shared setup observer synchronously reports a 1200 × 800 workspace.
beforeEach(() => { grids.current = [] })
afterEach(cleanup)

describe('LayoutRenderer', () => {
  it('uses 24 columns and 16 rows and serializes only active screen layout data', () => {
    render(<InterfaceTestHarness initialEditing={false} dispatch={vi.fn()} screenId="space" />)
    const layout = screen.getByTestId('layout-space')
    expect(layout).toHaveAttribute('data-columns', '24')
    expect(layout).toHaveAttribute('data-rows', '16')
    const serialized = JSON.parse(layout.getAttribute('data-layout') ?? '{}')
    expect(serialized).toEqual(createDefaultInterfaceDocument().screens.space)
    expect(layout.getAttribute('data-layout')).not.toContain('themeId')
    expect(layout.getAttribute('data-layout')).not.toContain('credits')
  })

  it('renders registered commands and blocks their execution in edit mode', async () => {
    const dispatch = vi.fn()
    render(<InterfaceTestHarness initialEditing dispatch={dispatch} screenId="space" />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Карта M' }))
    expect(dispatch).not.toHaveBeenCalled()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('executes the same registered command outside edit mode', async () => {
    const dispatch = vi.fn()
    render(<InterfaceTestHarness initialEditing={false} dispatch={dispatch} screenId="space" />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Карта M' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'map' })
  })

  it('keeps nested commands out of the top-level RGL scope', () => {
    render(<InterfaceTestHarness dispatch={vi.fn()} screenId="space" />)
    const topLevel = screen.getByTestId('layout-space')
    const nested = screen.getByTestId('layout-space-panel-space-hud')
    expect(topLevel).toHaveAttribute('data-parent-id', '')
    expect(nested).toHaveAttribute('data-parent-id', 'space-hud')
    expect(within(topLevel).getByRole('button', { name: 'Карта M' })).toHaveAttribute('data-command-id', 'space.map')
    expect(nested.querySelector('[data-item-id="space-map"]')).not.toBeNull()
    expect(topLevel.querySelector(':scope > [data-item-id="space-map"]')).toBeNull()
  })

  it('uses a numeric registered renderer connected to the actual market ticket', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { container } = render(<InterfaceTestHarness dispatch={dispatch} screenId="pilotTrade" />)
    const quantity = screen.getByRole('spinbutton', { name: 'Количество' })
    expect(quantity).toHaveAttribute('data-command-id', 'market.quantity')
    expect(quantity).toBeDisabled()

    await user.click(container.querySelector('[data-item-id="pilot-market-commodity-food"] button')!)
    expect(quantity).toBeEnabled()
    fireEvent.change(quantity, { target: { value: '3' } })
    await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'trade/buy', commodityId: 'food', quantity: 3 })
  })

  it('commits a stop as one history operation and preserves non-dragged geometry', async () => {
    const user = userEvent.setup()
    render(
      <InterfaceTestHarness initialEditing dispatch={vi.fn()} screenId="space">
        {(context) => <><LayoutRenderer screenId="space" workspace="hud" context={context} /><UndoLayout /></>}
      </InterfaceTestHarness>,
    )
    const original = screenItems()
    const grid = gridContaining('topbar-resources')
    act(() => grid.onDragStop([], null, { i: 'topbar-resources', x: 0, y: 1, w: 19, h: 1 }, null, new Event('dragstop')))
    expect(screenItems().find((item) => item.id === 'topbar-resources')).toMatchObject({ x: 0, y: 1 })
    expect(screenItems().filter((item) => item.id !== 'topbar-resources')).toEqual(original.filter((item) => item.id !== 'topbar-resources'))

    await user.click(screen.getByRole('button', { name: 'Отменить раскладку' }))
    expect(screenItems()).toEqual(original)
    await user.click(screen.getByRole('button', { name: 'Отменить раскладку' }))
    expect(screenItems()).toEqual(original)
  })

  it('moves panel descendants by the same committed delta', () => {
    const document = createDefaultInterfaceDocument()
    const source = document.screens.space.items
    document.screens.space.items = [
      { ...source.find((item) => item.id === 'space-hud')!, x: 0, y: 12 },
      { ...source.find((item) => item.id === 'space-map')!, x: 0, y: 13 },
    ]
    render(<InterfaceTestHarness initialEditing initialDocument={document} dispatch={vi.fn()} screenId="space" />)
    const grid = gridContaining('space-hud')
    act(() => grid.onDragStop([], null, { i: 'space-hud', x: 0, y: 11, w: 24, h: 4 }, null, new Event('dragstop')))
    expect(screenItems()).toEqual([
      expect.objectContaining({ id: 'space-hud', x: 0, y: 11 }),
      expect.objectContaining({ id: 'space-map', x: 0, y: 12 }),
    ])
  })

  it('keeps a bounded nested move scoped when the pointer hits the current panel', () => {
    const document = createDefaultInterfaceDocument()
    const source = document.screens.space.items
    document.screens.space.items = [
      { ...source.find((item) => item.id === 'space-hud')!, x: 0, y: 12, height: 4 },
      { ...source.find((item) => item.id === 'space-map')!, x: 0, y: 13 },
    ]
    render(<InterfaceTestHarness initialEditing initialDocument={document} dispatch={vi.fn()} screenId="space" />)
    globalThis.document.querySelector<HTMLElement>('[data-item-id="space-hud"]')!.getBoundingClientRect = () => ({
      x: 0, y: 600, width: 1200, height: 200, top: 600, right: 1200, bottom: 800, left: 0, toJSON: () => ({}),
    }) as DOMRect
    const event = new MouseEvent('dragstop', { clientX: 100, clientY: 650 })
    event.stopPropagation = vi.fn()
    const grid = gridContaining('space-map')
    act(() => grid.onDragStop([], null, { i: 'space-map', x: 2, y: 2, w: 3, h: 1 }, null, event))
    expect(event.stopPropagation).toHaveBeenCalledOnce()
    expect(screenItems()).toEqual([
      expect.objectContaining({ id: 'space-hud', x: 0, y: 12 }),
      expect.objectContaining({ id: 'space-map', parentId: 'space-hud', x: 2, y: 14 }),
    ])
  })

  it('atomically reparents a command into a compatible panel', () => {
    const document = createDefaultInterfaceDocument()
    const source = document.screens.space.items
    document.screens.space.items = [
      { ...source.find((item) => item.id === 'space-screen')!, hidden: false, x: 0, y: 0, width: 24, height: 8 },
      { ...source.find((item) => item.id === 'space-hud')!, x: 0, y: 8, width: 24, height: 8 },
      { ...source.find((item) => item.id === 'space-weapons-toggle')!, hidden: false, parentId: 'space-hud', x: 1, y: 9 },
    ]
    render(<InterfaceTestHarness initialEditing initialDocument={document} dispatch={vi.fn()} screenId="space" />)
    const bounds = (width: number, height: number) => ({
      x: 0, y: 0, width, height, top: 0, right: width, bottom: height, left: 0, toJSON: () => ({}),
    }) as DOMRect
    screen.getByTestId('layout-space').getBoundingClientRect = () => bounds(1200, 800)
    globalThis.document.querySelector<HTMLElement>('[data-item-id="space-screen"]')!.getBoundingClientRect = () => bounds(1200, 400)
    const event = new MouseEvent('dragstop', { clientX: 75, clientY: 225 })
    const grid = gridContaining('space-weapons-toggle')
    act(() => grid.onDragStop([], null, { i: 'space-weapons-toggle', x: 1, y: 4, w: 3, h: 1 }, null, event))
    expect(screenItems().find((item) => item.id === 'space-weapons-toggle')).toMatchObject({ parentId: 'space-screen', x: 1, y: 4 })
  })

  it('atomically detaches a nested command to absolute top-level geometry with one undo', async () => {
    const user = userEvent.setup()
    const document = createDefaultInterfaceDocument()
    const source = document.screens.space.items
    document.screens.space.items = [
      { ...source.find((item) => item.id === 'space-hud')!, x: 0, y: 12 },
      { ...source.find((item) => item.id === 'space-map')!, x: 0, y: 13 },
    ]
    render(
      <InterfaceTestHarness initialEditing initialDocument={document} dispatch={vi.fn()} screenId="space">
        {(context) => <><LayoutRenderer screenId="space" workspace="hud" context={context} /><UndoLayout /></>}
      </InterfaceTestHarness>,
    )
    const original = screenItems()
    screen.getByTestId('layout-space').getBoundingClientRect = () => ({
      x: 0, y: 0, width: 1200, height: 800, top: 0, right: 1200, bottom: 800, left: 0, toJSON: () => ({}),
    }) as DOMRect
    const event = new MouseEvent('dragstop', { clientX: 275, clientY: 275 })
    const grid = gridContaining('space-map')
    act(() => grid.onDragStop([], null, { i: 'space-map', x: 5, y: 1, w: 3, h: 1 }, null, event))

    expect(screenItems().find((item) => item.id === 'space-map')).toMatchObject({ parentId: null, x: 5, y: 5 })
    await user.click(screen.getByRole('button', { name: 'Отменить раскладку' }))
    expect(screenItems()).toEqual(original)
    await user.click(screen.getByRole('button', { name: 'Отменить раскладку' }))
    expect(screenItems()).toEqual(original)
  })

  it('treats viewport origin as a real pointer when detaching a nested command', () => {
    const document = createDefaultInterfaceDocument()
    const source = document.screens.space.items
    document.screens.space.items = [
      { ...source.find((item) => item.id === 'space-hud')!, x: 0, y: 12 },
      { ...source.find((item) => item.id === 'space-map')!, x: 0, y: 13 },
    ]
    render(<InterfaceTestHarness initialEditing initialDocument={document} dispatch={vi.fn()} screenId="space" />)
    screen.getByTestId('layout-space').getBoundingClientRect = () => ({
      x: 0, y: 0, width: 1200, height: 800, top: 0, right: 1200, bottom: 800, left: 0, toJSON: () => ({}),
    }) as DOMRect
    globalThis.document.querySelector<HTMLElement>('[data-item-id="space-hud"]')!.getBoundingClientRect = () => ({
      x: 0, y: 600, width: 1200, height: 200, top: 600, right: 1200, bottom: 800, left: 0, toJSON: () => ({}),
    }) as DOMRect
    const grid = gridContaining('space-map')
    act(() => grid.onDragStop([], null, { i: 'space-map', x: 5, y: 1, w: 3, h: 1 }, null, new MouseEvent('dragstop', { clientX: 0, clientY: 0 })))

    expect(screenItems().find((item) => item.id === 'space-map')).toMatchObject({ parentId: null, x: 0, y: 0 })
  })

  it('enforces registered minimums in pointer geometry and committed resize', () => {
    render(<InterfaceTestHarness initialEditing dispatch={vi.fn()} screenId="space" />)
    const grid = gridContaining('space-radar')
    expect(grid.layout.find((item) => item.i === 'space-radar')).toMatchObject({ minW: 5, minH: 5 })
    act(() => grid.onResizeStop([], null, { i: 'space-radar', x: 19, y: 0, w: 4, h: 4 }, null, new Event('resizestop')))
    expect(screenItems().find((item) => item.id === 'space-radar')).toMatchObject({ width: 5, height: 5, x: 19, y: 0 })
  })

  it('renders one registered range control synchronized with the numeric market quantity', async () => {
    const user = userEvent.setup()
    const { container } = render(<InterfaceTestHarness dispatch={vi.fn()} screenId="pilotTrade" />)
    await user.click(container.querySelector('[data-item-id="pilot-market-commodity-food"] button')!)
    const quantity = screen.getByRole('spinbutton', { name: 'Количество' })
    const slider = screen.getByRole('slider', { name: 'Количество ползунком' })

    expect(slider).toHaveAttribute('data-command-id', 'market.quantitySlider')
    expect(slider.closest('[data-item-id]')).toHaveAttribute('data-item-id', 'pilot-market-quantity-slider')
    expect(gridContaining('pilot-market-quantity-slider').layout.find((item) => item.i === 'pilot-market-quantity-slider'))
      .toMatchObject({ minW: 4, minH: 1 })
    fireEvent.change(slider, { target: { value: '4' } })
    expect(quantity).toHaveValue(4)
    fireEvent.change(quantity, { target: { value: '2' } })
    expect(slider).toHaveValue('2')
    expect(screen.getAllByRole('slider', { name: 'Количество ползунком' })).toHaveLength(1)
  })

  it('preserves initiative, range and destroyed-target state in production weapon commands', async () => {
    const user = userEvent.setup()
    const state = {
      ...initialGameState,
      selectedTargetId: 'pirate' as const,
      targetHull: { ...initialGameState.targetHull, pirate: 0 },
      weapons: initialGameState.weapons.map((weapon) => weapon.slotIndex === 0
        ? { ...weapon, targetId: 'trader' as const }
        : weapon.slotIndex === 1
          ? { ...weapon, targetId: 'pirate' as const }
          : weapon),
    }
    render(<InterfaceTestHarness initialState={state} dispatch={vi.fn()} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Оружие W' }))

    const outOfRange = screen.getByRole('button', { name: /^Слот 1 Лазер MK II/ })
    expect(outOfRange).toHaveAccessibleName(/Инициатива 8/)
    expect(outOfRange).toHaveAccessibleName(/Цель: Мирка/)
    expect(outOfRange).toHaveAccessibleName(/Вне дальности/)
    const destroyed = screen.getByRole('button', { name: /^Слот 2 Ракеты/ })
    expect(destroyed).toHaveAccessibleName(/Инициатива 5/)
    expect(destroyed).toHaveAccessibleName(/Цель: уничтожена/)
    expect(screen.getByRole('button', { name: 'Все на цель' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Все на цель' }))
      .toHaveAccessibleDescription('Цель уничтожена и недоступна для атаки')
  })
})

describe('complete interface defaults', () => {
  it('strictly validates every populated screen and restores every required command family', () => {
    const document = createDefaultInterfaceDocument()
    for (const screen of Object.values(document.screens)) expect(screen.items.length).toBeGreaterThan(0)
    expect(validateInterfaceDocument(document, registryIds)).toEqual({ success: true, document })

    const definitionIds = new Set(Object.values(document.screens).flatMap((screen) => screen.items.map((item) => item.definitionId)))
    for (const id of requiredCommandIds) expect(definitionIds).toContain(id)
    for (const id of Object.keys(commandRegistry)) expect(registryIds.commands).toContain(id)

    const bindings = new Set(Object.values(document.screens).flatMap((screen) => screen.items.flatMap((item) => item.binding
      ? [`${item.definitionId}:${item.binding.kind}:${item.binding.id}`]
      : [])))
    for (const { definitionId, binding } of bindingRegistry) {
      expect(bindings).toContain(`${definitionId}:${binding.kind}:${binding.id}`)
    }
  })
})
