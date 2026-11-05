import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { CommodityMarket } from './CommodityMarket'

afterEach(cleanup)

it('submits the selected quantity and disables an invalid quote', async () => {
  const user = userEvent.setup()
  const dispatch = vi.fn()
  render(<CommodityMarket state={initialGameState} dispatch={dispatch} />)
  await user.click(screen.getByRole('button', { name: /Пищевые блоки.*покупка/ }))
  await user.clear(screen.getByLabelText('Количество', { exact: true }))
  await user.type(screen.getByLabelText('Количество', { exact: true }), '3')
  await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))
  expect(dispatch).toHaveBeenCalledWith({ type: 'trade/buy', commodityId: 'food', quantity: 3 })
  await user.clear(screen.getByLabelText('Количество', { exact: true }))
  await user.type(screen.getByLabelText('Количество', { exact: true }), '999')
  expect(screen.getByRole('button', { name: 'Подтвердить покупку' })).toBeDisabled()
  expect(screen.getByText('Недостаточно товара на складе')).toBeVisible()
})

it('quotes the total and cargo after trade and accepts slider quantity', async () => {
  const user = userEvent.setup()
  const dispatch = vi.fn()
  render(<CommodityMarket state={initialGameState} dispatch={dispatch} />)
  await user.click(screen.getByRole('button', { name: /Пищевые блоки.*покупка/ }))
  const ticket = screen.getByRole('region', { name: 'Ордер на сделку' })
  expect(screen.getByText('Итого: 40 кр.')).toBeVisible()
  expect(screen.getByText('Трюм после сделки: 13 / 42')).toBeVisible()
  expect(screen.getByText('Склад: 20 · в трюме: 6')).toBeVisible()
  expect(within(ticket).getByText('Тренд: -4%')).toBeVisible()

  fireEvent.change(screen.getByLabelText('Количество ползунком'), { target: { value: '4' } })
  expect(screen.getByText('Итого: 160 кр.')).toBeVisible()
  expect(screen.getByText('Трюм после сделки: 16 / 42')).toBeVisible()
  await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))
  expect(dispatch).toHaveBeenCalledWith({ type: 'trade/buy', commodityId: 'food', quantity: 4 })
})

it('sets the affordable cargo-limited maximum and sells owned goods', async () => {
  const user = userEvent.setup()
  const dispatch = vi.fn()
  const state = { ...initialGameState, credits: 500, cargoCapacity: 15 }
  render(<CommodityMarket state={state} dispatch={dispatch} />)
  await user.click(screen.getByRole('button', { name: /Пищевые блоки.*покупка/ }))
  await user.click(screen.getByRole('button', { name: 'Max' }))
  expect(screen.getByLabelText('Количество', { exact: true })).toHaveValue(3)
  expect(screen.getByText('Итого: 120 кр.')).toBeVisible()

  await user.click(screen.getByRole('button', { name: /Пищевые блоки.*продажа/ }))
  await user.click(screen.getByRole('button', { name: 'Max' }))
  expect(screen.getByLabelText('Количество', { exact: true })).toHaveValue(6)
  expect(screen.getByText('Итого: 144 кр.')).toBeVisible()
  expect(screen.getByText('Трюм после сделки: 6 / 15')).toBeVisible()
  await user.click(screen.getByRole('button', { name: 'Подтвердить продажу' }))
  expect(dispatch).toHaveBeenCalledWith({ type: 'trade/sell', commodityId: 'food', quantity: 6 })
})

it('shows restricted-goods legality and risk without automatic confiscation', async () => {
  const user = userEvent.setup()
  render(<CommodityMarket state={initialGameState} dispatch={vi.fn()} />)
  const quote = screen.getByRole('button', { name: /Нелегальные наниты.*покупка/ })
  await user.click(quote)
  expect(within(quote).getByText('Запрещённый товар')).toBeVisible()
  expect(within(screen.getByRole('region', { name: 'Ордер на сделку' })).getByText('Запрещённый товар')).toBeVisible()
  expect(screen.getByText(/Риск: конфискация при проверке/)).toBeVisible()
  expect(screen.getByText('Сделка не конфискует товар автоматически')).toBeVisible()
})

it('registers its actual ticket, quantity action, domain reason, and confirmation', async () => {
  const user = userEvent.setup()
  const dispatch = vi.fn()
  const registerLocal = vi.fn()
  render(<CommodityMarket state={initialGameState} dispatch={dispatch} registerLocal={registerLocal} />)
  await user.click(screen.getByRole('button', { name: /Пищевые блоки.*покупка/ }))

  const selected = registerLocal.mock.lastCall?.[0]
  expect(selected.getMarketSelection()).toMatchObject({ commodityId: 'food', side: 'buy', quantity: 1, unavailableReason: null })
  act(() => selected.setQuantity(3))
  const updated = registerLocal.mock.lastCall?.[0]
  expect(updated.getMarketSelection()).toMatchObject({ quantity: 3, unavailableReason: null })
  act(() => updated.confirm())
  expect(dispatch).toHaveBeenCalledWith({ type: 'trade/buy', commodityId: 'food', quantity: 3 })
})

it('always exposes the current category before and after commodity selection', () => {
  const registerLocal = vi.fn()
  render(<CommodityMarket state={initialGameState} dispatch={vi.fn()} registerLocal={registerLocal} />)

  expect(registerLocal.mock.lastCall?.[0].getMarketSelection()).toMatchObject({
    category: 'all',
    commodityId: null,
    side: 'buy',
  })
  act(() => registerLocal.mock.lastCall?.[0].selectCategory('food'))
  expect(registerLocal.mock.lastCall?.[0].getMarketSelection()).toMatchObject({
    category: 'food',
    commodityId: null,
    side: 'buy',
  })
  act(() => registerLocal.mock.lastCall?.[0].selectCommodity('food', 'sell'))
  expect(registerLocal.mock.lastCall?.[0].getMarketSelection()).toMatchObject({
    category: 'food',
    commodityId: 'food',
    side: 'sell',
  })
})
