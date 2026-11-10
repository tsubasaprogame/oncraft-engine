import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState, targetsForSystem } from '../data/demo'
import type { RouteState, TargetId } from '../types'
import { SpaceScreen } from './SpaceScreen'

afterEach(cleanup)

function routeTo(targetId: TargetId, daysRemaining: number, awaitingJump = false): RouteState {
  return {
    targetId,
    destinationSystem: targetId === 'jump-vega' ? 'vega' : null,
    daysRemaining,
    fuelCost: targetId === 'jump-vega' ? 8 : 0,
    awaitingJump,
  }
}

describe('SpaceScreen', () => {
  it('leaves the configurable space HUD to its commands without duplicate ship status', () => {
    const { container } = render(
      <SpaceScreen state={{ ...initialGameState, runtime: 'live', shipName: 'Starter Ship' }} dispatch={vi.fn()} variant="hud" />,
    )

    expect(container).toBeEmptyDOMElement()
    expect(screen.queryByText('Starter Ship')).not.toBeInTheDocument()
    expect(screen.queryByText('Свободный полёт')).not.toBeInTheDocument()
    expect(screen.queryByText('Скорость')).not.toBeInTheDocument()
    expect(screen.queryByRole('meter', { name: 'Корпус' })).not.toBeInTheDocument()
  })

  it('selects a pilot and exposes communication and scanning', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { rerender } = render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    await user.click(within(screen.getByRole('group', { name: 'Объекты тактической сцены' })).getByRole('button', { name: 'Выбрать Мирка' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'target/select', targetId: 'trader' })
    rerender(<SpaceScreen state={{ ...initialGameState, selectedTargetId: 'trader' }} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Связь T' })).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Сканер I' })).toBeEnabled()
    await user.click(screen.getByRole('button', { name: 'Связь T' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'communication' })
    await user.click(screen.getByRole('button', { name: 'Сканер I' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'scan' })
  })

  it('selects targets from the radar', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    const radar = screen.getByRole('group', { name: 'Радар' })
    await user.click(within(radar).getByRole('button', { name: 'Выбрать Ржавый' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'target/select', targetId: 'pirate' })
  })

  it('labels the compact radar with the real number of contacts', () => {
    render(<SpaceScreen state={initialGameState} dispatch={vi.fn()} />)
    const radar = screen.getByRole('group', { name: 'Радар' })
    expect(radar.querySelector('.radar-caption')).toHaveTextContent(
      `РАДАР · ${targetsForSystem(initialGameState.systemId, initialGameState.targets).filter((target) => target.inRadar).length}`,
    )
  })

  it('sets and clears a route with explicit commands', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { rerender } = render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Маршрут' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'route/set', targetId: 'earth' })
    rerender(<SpaceScreen state={{ ...initialGameState, route: routeTo('earth', 2) }} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Отменить маршрут' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'route/clear' })
  })

  it('offers pilot actions only to pilots and port actions only to ports', () => {
    const dispatch = vi.fn()
    const { rerender } = render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Цены' })).toBeEnabled()
    expect(screen.queryByRole('button', { name: 'Связь T' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Сканер I' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Прыжок' })).not.toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...initialGameState, selectedTargetId: 'pirate' }} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Связь T' })).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Сканер I' })).toBeEnabled()
    expect(screen.queryByRole('button', { name: 'Цены' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Сесть' })).not.toBeInTheDocument()
  })

  it('gates landing on arrival at the selected port', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { rerender } = render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Сесть' })).not.toBeInTheDocument()
    expect(screen.getByText(/Для посадки завершите маршрут/)).toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...initialGameState, route: routeTo('station', 0) }} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Сесть' })).not.toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...initialGameState, route: routeTo('earth', 2) }} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Сесть' })).not.toBeInTheDocument()
    expect(screen.getByText('До посадки: 2 ход.')).toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...initialGameState, route: routeTo('earth', 0) }} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Сесть' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'screen/land' })
  })

  it('gates jumping on arrival at the selected jump point', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, selectedTargetId: 'jump-vega' as const }
    const { rerender } = render(<SpaceScreen state={state} dispatch={dispatch} />)
    expect(screen.getByText('Назначение: Вега')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Прыжок' })).not.toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...state, route: routeTo('jump-vega', 1) }} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Прыжок' })).not.toBeInTheDocument()
    rerender(<SpaceScreen state={{ ...state, route: routeTo('jump-vega', 0, true) }} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Прыжок' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'jump/perform' })
  })

  it('requires accessible confirmation before replacing an active route', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, selectedTargetId: 'trader' as const, route: routeTo('earth', 2) }
    render(<SpaceScreen state={state} dispatch={dispatch} />)

    await user.click(screen.getByRole('button', { name: 'Заменить маршрут' }))
    const confirmation = screen.getByRole('group', { name: 'Замена маршрута' })
    expect(within(confirmation).getByText('Заменить маршрут к Земле на маршрут к Мирка?')).toBeVisible()
    await user.click(within(confirmation).getByRole('button', { name: 'Оставить маршрут' }))
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'route/set' }))

    await user.click(screen.getByRole('button', { name: 'Заменить маршрут' }))
    await user.click(screen.getByRole('button', { name: 'Подтвердить замену' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'route/set', targetId: 'trader' })
  })

  it('draws route geometry to the actual selected target coordinates', () => {
    const state = { ...initialGameState, selectedTargetId: 'pirate' as const, route: routeTo('pirate', 1) }
    const { container } = render(<SpaceScreen state={state} dispatch={vi.fn()} />)

    expect(container.querySelector('.route-line path')).toHaveAttribute('d', expect.stringMatching(/81 55$/))
  })

  it('opens the weapon rail by pointer and assigns only the active slot', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<SpaceScreen state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Оружие W' }))
    const rail = screen.getByRole('group', { name: 'Оружие' })
    const laser = within(rail).getByRole('button', { name: /^Слот 1 Лазер MK II/ })
    const missiles = within(rail).getByRole('button', { name: /^Слот 2 Ракеты/ })
    expect(laser).toHaveAttribute('aria-pressed', 'true')
    await user.click(missiles)
    expect(missiles).toHaveAttribute('aria-pressed', 'true')
    const scene = screen.getByRole('group', { name: 'Объекты тактической сцены' })
    await user.click(within(scene).getByRole('button', { name: 'Выбрать Ржавый' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'target/select', targetId: 'pirate' })
    expect(dispatch).toHaveBeenCalledWith({ type: 'weapon/assign', slotIndex: 1, targetId: 'pirate' })
    expect(dispatch).not.toHaveBeenCalledWith({ type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' })
  })

  it('explains and disables mass targeting when the selected target is lost', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<SpaceScreen state={{ ...initialGameState, selectedTargetId: null }} dispatch={dispatch} weaponsOpen />)

    const rail = screen.getByRole('group', { name: 'Оружие' })
    expect(within(rail).getByRole('button', { name: 'Все на цель' })).toBeDisabled()
    expect(within(rail).getByRole('button', { name: 'Неназначенные' })).toBeDisabled()
    expect(within(rail).getByText('Выберите цель, чтобы назначить оружие')).toBeVisible()
    await user.click(within(rail).getByRole('button', { name: 'Все на цель' }))
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'weapon/assignAll' }))
  })

  it('provides weapon commands and marks an assigned target out of range', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = {
      ...initialGameState,
      selectedTargetId: 'trader' as const,
      weapons: initialGameState.weapons.map((weapon) => weapon.slotIndex === 3 ? { ...weapon, targetId: 'trader' as const } : weapon),
    }
    const { container } = render(<SpaceScreen state={state} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Оружие W' }))
    const rail = screen.getByRole('group', { name: 'Оружие' })
    expect(container.querySelectorAll('.weapon-range')).toHaveLength(1)
    expect(within(rail).getByText('Вне дальности')).toBeInTheDocument()
    await user.click(within(rail).getByRole('button', { name: 'Все на цель' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'weapon/assignAll', targetId: 'trader', onlyUnassigned: false })
    await user.click(within(rail).getByRole('button', { name: 'Неназначенные' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'weapon/assignAll', targetId: 'trader', onlyUnassigned: true })
    await user.click(within(rail).getByRole('button', { name: 'Снять' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'weapon/clear', slotIndex: 0 })
    await user.click(within(rail).getByRole('button', { name: 'Снять все' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'weapon/clearAll' })
  })
})

describe('desktop shell integration', () => {
  it('omits the shield meter and unavailable legacy overlay controls', async () => {
    const { default: App } = await import('../App')
    render(<App />)
    expect(screen.queryByText('64')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Сохранить игру' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Открыть корабль и модули' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Карта M' })).toBeInTheDocument()
  })

  it('advances a real route, lands on arrival, and takes off through dispatch', async () => {
    const user = userEvent.setup()
    const { default: App } = await import('../App')
    render(<App />)
    await user.click(screen.getByRole('button', { name: 'Маршрут' }))
    expect(screen.queryByRole('button', { name: 'Сесть' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    expect(screen.getByText('Ход 14')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Сесть' }))
    expect(screen.getByRole('heading', { level: 1, name: 'Космопорт «Восток»' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Взлететь' }))
    expect(screen.getByRole('region', { name: 'Тактическая сцена системы sol' })).toBeInTheDocument()
  })
})
