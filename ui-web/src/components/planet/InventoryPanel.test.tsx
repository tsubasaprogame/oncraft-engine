import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { InventoryPanel } from './InventoryPanel'

afterEach(cleanup)

describe('InventoryPanel', () => {
  it('pages real ship cargo and opens ship loadout', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = {
      ...initialGameState,
      commodities: Array.from({ length: 10 }, (_, index) => ({
        ...initialGameState.commodities[0], id: `cargo-${index}`, name: `Груз ${index}`, owned: index + 1,
      })),
    }
    render(<InventoryPanel state={state} dispatch={dispatch} />)

    expect(screen.getByRole('button', { name: /Груз 0/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Груз 8/ })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Следующая страница' }))
    expect(screen.getByRole('button', { name: /Груз 8/ })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'В корабль' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'ship' })
  })

  it('dispatches a live item transfer without locally changing cargo', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = {
      ...initialGameState,
      runtime: 'live' as const,
      player: { id: 'player-1', name: 'Рейнджер', reputation: {} },
      inventory: [{ templateId: 'iron', name: 'Железо', count: 5 }],
      tradePartners: [{ id: 'player-2', name: 'Мира', reputation: {} }],
    }
    render(<InventoryPanel state={state} dispatch={dispatch} />)

    expect(screen.getByTestId('trade-local-player')).toHaveTextContent('Рейнджер · player-1')
    await user.selectOptions(screen.getByLabelText('Получатель'), 'player-2')
    await user.selectOptions(screen.getByLabelText('Предмет для передачи'), 'iron')
    await user.clear(screen.getByLabelText('Количество для передачи'))
    await user.type(screen.getByLabelText('Количество для передачи'), '2')
    await user.click(screen.getByRole('button', { name: 'Передать предметы' }))

    expect(dispatch).toHaveBeenCalledWith({
      type: 'inventory/transfer', recipientId: 'player-2', templateId: 'iron', quantity: 2,
    })
    expect(state.inventory[0].count).toBe(5)
  })

  it('disables transfer when no authoritative recipient is connected', () => {
    render(<InventoryPanel state={{ ...initialGameState, runtime: 'live' }} dispatch={vi.fn()} />)

    expect(screen.getByText('Нет подключённых игроков для обмена.')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Передать предметы' })).toBeDisabled()
  })

  it('does not invent a personal inventory in live mode', () => {
    render(<InventoryPanel state={{ ...initialGameState, runtime: 'live' }} dispatch={vi.fn()} />)
    expect(screen.getByText('Личный инвентарь пока не передан игровым миром.')).toBeVisible()
    expect(screen.queryByText(/18 кг|Пакет данных/)).not.toBeInTheDocument()
  })
})
