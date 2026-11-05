import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { CommunicationPanel } from './CommunicationPanel'

afterEach(cleanup)

describe('CommunicationPanel', () => {
  it('opens pilot trading rather than the planetary market', async () => {
    const dispatch = vi.fn()
    const state = { ...initialGameState, selectedTargetId: 'trader' as const }
    render(<CommunicationPanel state={state} dispatch={dispatch} />)
    await userEvent.setup().click(screen.getByRole('button', { name: 'Торговать' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'pilotTrade' })
    expect(dispatch).not.toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'market' })
  })

  it('shows pilot details and honest demo limits instead of a fictitious alliance', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, selectedTargetId: 'trader' as const }
    render(<CommunicationPanel state={state} dispatch={dispatch} />)

    expect(screen.getByRole('heading', { name: 'Мирка' })).toBeInTheDocument()
    expect(screen.getByText('Нейтральный пилот')).toBeInTheDocument()
    expect(screen.getByText('Обмен маршрутами и торговля')).toBeInTheDocument()
    expect(screen.getByText(/Мирка: На связи/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Маршрут и цены' }))
    expect(screen.getByText(/До Веги 2 ход\./)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Предложить союз' }))
    expect(screen.getByText('Союз недоступен в демо: репутация и отношения пилота не изменяются')).toBeInTheDocument()
    expect(screen.queryByText(/Союз принят/)).not.toBeInTheDocument()

    dispatch.mockClear()
    await user.click(screen.getByRole('button', { name: 'Завершить связь' }))
    expect(dispatch).toHaveBeenCalledExactlyOnceWith({ type: 'overlay/close' })
  })

  it('requires explicit robbery confirmation without claiming combat or cargo effects', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = { ...initialGameState, selectedTargetId: 'pirate' as const }
    render(<CommunicationPanel state={state} dispatch={dispatch} />)

    await user.click(screen.getByRole('button', { name: 'Прекратить атаку' }))
    expect(screen.getByText('Прекращение атаки недоступно в демо: переговоры не изменяют состояние боя')).toBeInTheDocument()
    expect(screen.queryByText(/Прекращаю атаку/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Угроза и ограбление' }))
    expect(screen.getByText(/Требуется второе подтверждение/)).toBeInTheDocument()
    expect(screen.queryByText(/Груз передан/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Подтвердить ограбление' }))
    expect(screen.getByText('Ограбление недоступно в демо: груз и кредиты не изменены')).toBeInTheDocument()
    expect(screen.queryByText(/Груз передан/)).not.toBeInTheDocument()
    expect(dispatch).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: 'Завершить связь' }))
    expect(dispatch).toHaveBeenCalledExactlyOnceWith({ type: 'overlay/close' })
  })

  it('explains when no pilot is selected', () => {
    render(<CommunicationPanel state={initialGameState} dispatch={vi.fn()} />)
    expect(screen.getByText('Для связи выберите торговца или корсара')).toBeInTheDocument()
  })
})
