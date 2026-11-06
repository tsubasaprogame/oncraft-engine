import { act, cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { ShipLoadout } from './ShipLoadout'

afterEach(cleanup)

describe('ShipLoadout', () => {
  it('installs a compatible cargo module into the selected slot', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, cargoModules: ['scanner-mk2', 'laser-mk3'] }
    render(<ShipLoadout state={state} dispatch={dispatch} />)

    await user.click(screen.getByRole('tab', { name: 'Сканер' }))
    expect(within(screen.getByRole('region', { name: 'Установленный модуль' })).getByText('Сканер MK I')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Лазер MK III/ })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    await user.click(screen.getByRole('button', { name: 'Установить' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
  })

  it('exposes all five weapon slots plus scanner and engine', () => {
    render(<ShipLoadout state={initialGameState} dispatch={vi.fn()} />)

    for (const label of ['Оружие 1', 'Оружие 2', 'Оружие 3', 'Оружие 4', 'Оружие 5', 'Сканер', 'Двигатель']) {
      expect(screen.getByRole('tab', { name: label })).toBeInTheDocument()
    }
  })

  it('shows returned zero-price reference modules as cargo after a swap', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, cargoModules: ['scanner-mk1'], installedModules: { ...initialGameState.installedModules, scanner: 'scanner-mk2' }, scannerPower: 72 }
    render(<ShipLoadout state={state} dispatch={dispatch} />)
    await user.click(screen.getByRole('tab', { name: 'Сканер' }))
    expect(within(screen.getByRole('region', { name: 'Установленный модуль' })).getByText('Сканер MK II')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Сканер MK I/ })).toBeInTheDocument()
  })

  it('explains when the selected slot has no compatible cargo', () => {
    render(<ShipLoadout state={initialGameState} dispatch={vi.fn()} />)
    expect(screen.getByRole('button', { name: 'Установить' })).toBeDisabled()
    expect(screen.getByText('В трюме нет совместимых модулей для выбранного слота')).toBeVisible()
  })

  it('groups duplicate cargo modules into one selectable item with quantity', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, cargoModules: ['scanner-mk2', 'scanner-mk2'] }
    render(<ShipLoadout state={state} dispatch={dispatch} />)
    await user.click(screen.getByRole('tab', { name: 'Сканер' }))

    const cargoItems = screen.getAllByRole('button', { name: /Сканер MK II/ })
    expect(cargoItems).toHaveLength(1)
    expect(cargoItems[0]).toHaveTextContent('2 шт.')
    await user.click(cargoItems[0])
    await user.click(screen.getByRole('button', { name: 'Установить' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
  })

  it('keeps the B8 ship command layout stable when changing modules', async () => {
    const user = userEvent.setup()
    const { container } = render(<ShipLoadout state={initialGameState} dispatch={vi.fn()} />)
    const layout = container.querySelector('[data-testid="ship-loadout"]')
    expect(layout).toHaveClass('ship-command-layout')

    await user.click(screen.getByRole('tab', { name: 'Сканер' }))
    expect(container.querySelector('[data-testid="ship-loadout"]')).toBe(layout)
    expect(layout).toHaveClass('ship-command-layout')
  })

  it('shows real live module power without offering unsupported installation', async () => {
    const user = userEvent.setup()
    const state = {
      ...initialGameState,
      runtime: 'live' as const,
      modules: initialGameState.modules.map((module) => ({ ...module, slotIndex: 5, enabled: true, energyAllocation: 3 })),
      installedModules: { 'slot-5': 'scanner-mk1' },
    }
    render(<ShipLoadout state={state} dispatch={vi.fn()} />)
    expect(screen.queryByRole('button', { name: 'Установить' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('tab', { name: 'Слот 5' }))
    expect(screen.getByText('Питание')).toBeInTheDocument()
    expect(screen.getByText('3', { exact: true })).toBeInTheDocument()
    expect(screen.queryByText(/Реактор R-2/)).not.toBeInTheDocument()
  })

  it('registers the selected slot, compatible cargo, and install action', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const registerLocal = vi.fn()
    const state = { ...initialGameState, cargoModules: ['scanner-mk2'] }
    render(<ShipLoadout state={state} dispatch={dispatch} registerLocal={registerLocal} />)
    await user.click(screen.getByRole('tab', { name: 'Сканер' }))

    const local = registerLocal.mock.lastCall?.[0]
    expect(local.getLoadoutSelection()).toEqual({
      slotId: 'scanner',
      moduleId: 'scanner-mk2',
      unavailableReason: null,
      compatibleModuleIds: ['scanner-mk2'],
    })
    act(() => local.confirm())
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
  })
})
