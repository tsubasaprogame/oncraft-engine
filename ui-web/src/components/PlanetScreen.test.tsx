import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../data/demo'
import { PlanetScreen } from './PlanetScreen'

afterEach(cleanup)

describe('PlanetScreen', () => {
  it('uses separate equipment, market, ship, and takeoff commands', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const planet = { ...initialGameState, screen: 'planet' as const }
    const { rerender } = render(<PlanetScreen state={planet} dispatch={dispatch} />)

    for (const name of ['Космопорт', 'Оборудование', 'Товарный рынок', 'Корабль']) {
      expect(screen.getByRole('tab', { name })).toBeInTheDocument()
    }
    await user.click(screen.getByRole('tab', { name: 'Оборудование' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'planet/mode', mode: 'equipment' })
    rerender(<PlanetScreen state={{ ...planet, planetMode: 'equipment' }} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Купить в трюм' })).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: 'Товарный рынок' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'planet/mode', mode: 'market' })
    rerender(<PlanetScreen state={{ ...planet, planetMode: 'market' }} dispatch={dispatch} />)
    expect(screen.getByRole('heading', { level: 1, name: 'Товарный рынок' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Пищевые блоки.*покупка/ })).toBeVisible()
    expect(screen.getByRole('button', { name: /Пищевые блоки.*продажа/ })).toBeVisible()
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'overlay/open' }))

    await user.click(screen.getByRole('tab', { name: 'Корабль' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'planet/mode', mode: 'ship' })
    rerender(<PlanetScreen state={{ ...planet, planetMode: 'ship' }} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Установить' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Взлететь' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'screen/takeoff' })
  })
})
