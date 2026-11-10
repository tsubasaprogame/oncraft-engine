import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { PlayerPanel } from './PlayerPanel'

afterEach(cleanup)

describe('PlayerPanel', () => {
  it('shows the current pilot summary and signed faction reputation', () => {
    render(<PlayerPanel state={initialGameState} dispatch={vi.fn()} />)

    expect(screen.getByTestId('player-panel')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Рейнджер' })).toBeInTheDocument()
    expect(screen.getByText('ID · ranger-01')).toBeInTheDocument()
    expect(screen.getByText(/12\s*840/)).toBeInTheDocument()
    expect(screen.getByText('Содружество')).toBeInTheDocument()
    expect(screen.getByText('+32')).toBeInTheDocument()
    expect(screen.getByText('Корсары')).toBeInTheDocument()
    expect(screen.getByText('−15')).toBeInTheDocument()
  })

  it('opens related sections through the existing overlay actions', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<PlayerPanel state={initialGameState} dispatch={dispatch} />)

    await user.click(screen.getByRole('button', { name: 'Корабль' }))
    await user.click(screen.getByRole('button', { name: 'Инвентарь' }))
    await user.click(screen.getByRole('button', { name: 'Журнал' }))

    expect(dispatch.mock.calls.map(([action]) => action)).toEqual([
      { type: 'overlay/open', overlay: 'ship' },
      { type: 'overlay/open', overlay: 'inventory' },
      { type: 'overlay/open', overlay: 'quests' },
    ])
  })

  it('shows an honest empty reputation state', () => {
    render(<PlayerPanel state={{
      ...initialGameState,
      player: { id: 'player-1', name: 'Ranger', reputation: {} },
    }} dispatch={vi.fn()} />)

    expect(screen.getByText('Репутационных связей пока нет.')).toBeInTheDocument()
  })

  it('does not restore demo identity when a live profile is missing', () => {
    render(<PlayerPanel state={{ ...initialGameState, runtime: 'live', player: null }} dispatch={vi.fn()} />)

    expect(screen.getByText('Профиль пилота не передан')).toBeInTheDocument()
    expect(screen.queryByRole('heading', { name: 'Рейнджер' })).not.toBeInTheDocument()
  })
})
