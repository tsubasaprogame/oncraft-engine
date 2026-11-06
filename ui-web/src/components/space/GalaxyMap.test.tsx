import { useReducer } from 'react'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { gameReducer } from '../../state/gameReducer'
import type { RouteState } from '../../types'
import { GalaxyMap } from './GalaxyMap'

afterEach(cleanup)

const awaitingRoute: RouteState = {
  targetId: 'jump-vega',
  destinationSystem: 'vega',
  daysRemaining: 0,
  fuelCost: 8,
  awaitingJump: true,
}

function LowFuelMap() {
  const [state, dispatch] = useReducer(gameReducer, { ...initialGameState, fuel: 3, overlay: 'map' as const })
  return (
    <>
      <GalaxyMap state={state} dispatch={dispatch} />
      <span data-testid="low-fuel-system">{state.systemId}</span>
      <span data-testid="low-fuel-route">{state.route?.targetId ?? 'null'}</span>
      {state.notice && <div role="status">{state.notice}</div>}
    </>
  )
}

describe('GalaxyMap', () => {
  it('draws a directed Sol to Vega route and shows jump-point travel data', async () => {
    const user = userEvent.setup()
    render(<GalaxyMap state={initialGameState} dispatch={vi.fn()} />)
    const vega = screen.getByRole('button', { name: /Вега/ })
    await user.click(vega)

    expect(vega).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText('8', { exact: true })).toBeInTheDocument()
    expect(screen.getByText('38', { exact: true })).toBeInTheDocument()
    expect(screen.getByText('2 ход.', { exact: true })).toBeInTheDocument()
    expect(screen.getByText('Через точку перехода «Вега»')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Проложить к точке перехода' })).toBeEnabled()
  })

  it('sets the jump-point route and then closes', async () => {
    const dispatch = vi.fn()
    render(<GalaxyMap state={initialGameState} dispatch={dispatch} />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Проложить к точке перехода' }))
    expect(dispatch).toHaveBeenNthCalledWith(1, { type: 'route/set', targetId: 'jump-vega' })
    expect(dispatch).toHaveBeenNthCalledWith(2, { type: 'overlay/close' })
  })

  it('offers jump only while the jump point awaits arrival', async () => {
    const dispatch = vi.fn()
    const { rerender } = render(<GalaxyMap state={initialGameState} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Прыжок' })).not.toBeInTheDocument()

    rerender(<GalaxyMap state={{ ...initialGameState, route: { ...awaitingRoute, awaitingJump: false } }} dispatch={dispatch} />)
    expect(screen.queryByRole('button', { name: 'Прыжок' })).not.toBeInTheDocument()

    rerender(<GalaxyMap state={{ ...initialGameState, route: awaitingRoute }} dispatch={dispatch} />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Прыжок' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'jump/perform' })
    expect(dispatch).not.toHaveBeenCalledWith({ type: 'overlay/close' })
  })

  it('uses the real reducer low-fuel reason without changing system or route', async () => {
    const user = userEvent.setup()
    const reason = 'Недостаточно топлива: требуется 8, доступно 3'
    render(<LowFuelMap />)
    expect(screen.queryByText(reason)).not.toBeInTheDocument()
    expect(screen.getByTestId('low-fuel-system')).toHaveTextContent('sol')
    expect(screen.getByTestId('low-fuel-route')).toHaveTextContent('null')

    await user.click(screen.getByRole('button', { name: 'Проложить к точке перехода' }))

    expect(screen.getByRole('status')).toHaveTextContent(reason)
    expect(screen.getByTestId('low-fuel-system')).toHaveTextContent('sol')
    expect(screen.getByTestId('low-fuel-route')).toHaveTextContent('null')
  })

  it('switches projection without replacing or hiding the shared map plane', async () => {
    const user = userEvent.setup()
    const { container } = render(<GalaxyMap state={initialGameState} dispatch={vi.fn()} />)
    const plane = screen.getByTestId('galaxy-map-plane')
    const map = container.querySelector('.galaxy-map')

    expect(map).toHaveAttribute('data-view', '2d')
    await user.click(screen.getByRole('button', { name: '3D' }))

    expect(screen.getByTestId('galaxy-map-plane')).toBe(plane)
    expect(plane).toBeVisible()
    expect(map).toHaveAttribute('data-view', '3d')
    expect(screen.getByRole('button', { name: '3D' })).toHaveAttribute('aria-pressed', 'true')
    expect(container.querySelectorAll('.galaxy-map-plane')).toHaveLength(1)

    await user.click(screen.getByRole('button', { name: '2D' }))
    expect(screen.getByTestId('galaxy-map-plane')).toBe(plane)
    expect(map).toHaveAttribute('data-view', '2d')
  })

  it('shows one jump and the segment fuel cost from the current game state', () => {
    const state = {
      ...initialGameState,
      targets: initialGameState.targets.map((target) => target.id === 'jump-vega' ? { ...target, fuelCost: 11 } : target),
    }
    render(<GalaxyMap state={state} dispatch={vi.fn()} />)

    expect(screen.getByTestId('galaxy-route-total')).toHaveTextContent('1 переход · 11 ⛽')
    expect(screen.getByTestId('galaxy-route-segment')).toHaveTextContent('Сол → Вега · 1 прыжок · 11 ⛽')
  })

  it('does not invent demo fuel for a live route with unknown cost', () => {
    const state = {
      ...initialGameState,
      runtime: 'live' as const,
      targets: initialGameState.targets.map((target) => target.id === 'jump-vega' ? { ...target, fuelCost: 0 } : target),
    }
    render(<GalaxyMap state={state} dispatch={vi.fn()} />)

    expect(screen.getByTestId('galaxy-route-total')).toHaveTextContent('1 переход · ⛽ —')
    expect(screen.getByTestId('galaxy-route-segment')).toHaveTextContent('Сол → Вега · 1 прыжок · ⛽ —')
    expect(screen.getByTestId('galaxy-route-segment')).not.toHaveTextContent('8 ⛽')
  })
})
