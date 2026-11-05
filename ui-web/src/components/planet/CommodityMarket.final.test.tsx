import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useReducer } from 'react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { gameReducer } from '../../state/gameReducer'
import type { GameState } from '../../types'
import { CommodityMarket } from './CommodityMarket'

afterEach(cleanup)

function MarketHarness({ initialState = initialGameState }: { initialState?: GameState }) {
  const [state, dispatch] = useReducer(gameReducer, initialState)
  return <CommodityMarket state={state} dispatch={dispatch} />
}

const buyColumn = () => screen.getByRole('region', { name: 'Покупка товаров' })
const sellColumn = () => screen.getByRole('region', { name: 'Продажа товаров' })

describe('commodity final acceptance', () => {
  it('shows trend and legality on each quote row, not only on the ticket', () => {
    render(<CommodityMarket state={initialGameState} dispatch={vi.fn()} />)
    const food = within(buyColumn()).getByRole('button', { name: /Пищевые блоки.*покупка/ })
    expect(within(food).getByText('Тренд: -4%')).toBeVisible()
    expect(within(food).getByText('Легальный товар')).toBeVisible()
    const nanites = within(buyColumn()).getByRole('button', { name: /Нелегальные наниты.*покупка/ })
    expect(within(nanites).getByText('Тренд: +18%')).toBeVisible()
    expect(within(nanites).getByText('Запрещённый товар')).toBeVisible()
  })

  it('disables Max and both quantity controls when no purchase is possible', async () => {
    const user = userEvent.setup()
    const commodities = initialGameState.commodities.map((item) => item.id === 'food' ? { ...item, stock: 0 } : item)
    render(<CommodityMarket state={{ ...initialGameState, commodities }} dispatch={vi.fn()} />)
    await user.click(within(buyColumn()).getByRole('button', { name: /Пищевые блоки.*покупка/ }))

    const number = screen.getByLabelText('Количество', { exact: true })
    const range = screen.getByLabelText('Количество ползунком', { exact: true })
    expect(number).toHaveValue(0)
    expect(number).toHaveAttribute('max', '0')
    expect(number).toBeDisabled()
    expect(range).toHaveValue('0')
    expect(range).toHaveAttribute('max', '0')
    expect(range).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Max' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Подтвердить покупку' })).toBeDisabled()
  })

  it('keeps number and range synchronized and resets a completed ticket to a valid quantity', async () => {
    const user = userEvent.setup()
    render(<MarketHarness />)
    await user.click(within(buyColumn()).getByRole('button', { name: /Пищевые блоки.*покупка/ }))
    const number = screen.getByLabelText('Количество', { exact: true })
    const range = screen.getByLabelText('Количество ползунком', { exact: true })
    await user.clear(number)
    await user.type(number, '3')
    expect(range).toHaveValue('3')
    await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))

    expect(number).toHaveValue(1)
    expect(range).toHaveValue('1')
    expect(screen.getByText('Склад: 17 · в трюме: 9')).toBeVisible()
    expect(screen.getByText('Итого: 40 кр.')).toBeVisible()
    const balance = screen.getByText('Баланс')
    expect(balance).toBeVisible()
    expect(balance).toHaveTextContent(`${(12840 - 120).toLocaleString('ru-RU').replace(/\u00a0/g, ' ')} кр.`)
    expect(within(buyColumn()).getByRole('button', { name: /Пищевые блоки.*покупка/ })).toHaveTextContent('Склад 17')
    expect(within(sellColumn()).getByRole('button', { name: /Пищевые блоки.*продажа/ })).toHaveTextContent('В трюме 9')
  })
})
