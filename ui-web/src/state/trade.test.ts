import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { gameReducer } from './gameReducer'
import { applyTrade, cargoUsed, tradeError } from './trade'

describe('commodity trading', () => {
  it('applies quantity, stock, credits, and cargo atomically', () => {
    const result = gameReducer(initialGameState, { type: 'trade/buy', commodityId: 'food', quantity: 3 })
    expect(result.credits).toBe(initialGameState.credits - 120)
    expect(result.commodities[0]).toMatchObject({ stock: 17, owned: 9 })
    expect(cargoUsed(result)).toBe(cargoUsed(initialGameState) + 3)
  })
  it('rejects unaffordable and over-capacity quantities', () => {
    expect(tradeError({ ...initialGameState, credits: 10 }, 'buy', 'food', 1)).toBe('Недостаточно кредитов')
    expect(tradeError({ ...initialGameState, cargoCapacity: 12 }, 'buy', 'food', 1)).toBe('Недостаточно места в трюме')
  })

  it('uses the sell price and returns cargo capacity on sale', () => {
    const result = gameReducer(initialGameState, { type: 'trade/sell', commodityId: 'food', quantity: 3 })
    expect(result.credits).toBe(initialGameState.credits + 72)
    expect(result.commodities[0]).toMatchObject({ stock: 23, owned: 3 })
    expect(cargoUsed(result)).toBe(cargoUsed(initialGameState) - 3)
    expect(result.notice).toBe('Продано: Пищевые блоки ×3')
  })

  it.each([0, -1, 1.5, Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY, Number.MAX_SAFE_INTEGER + 1, 1e292])('rejects invalid quantity %s without a partial transaction', (quantity) => {
    const result = gameReducer(initialGameState, { type: 'trade/buy', commodityId: 'food', quantity })
    expect(result.credits).toBe(initialGameState.credits)
    expect(result.commodities).toEqual(initialGameState.commodities)
    expect(result.notice).toBe('Укажите целое количество больше нуля')
  })

  it('rejects missing stock and owned goods without changing credits or commodities', () => {
    const stockResult = gameReducer(initialGameState, { type: 'trade/buy', commodityId: 'food', quantity: 21 })
    expect(stockResult).toMatchObject({ credits: initialGameState.credits, commodities: initialGameState.commodities, notice: 'Недостаточно товара на складе' })

    const ownedResult = gameReducer(initialGameState, { type: 'trade/sell', commodityId: 'food', quantity: 7 })
    expect(ownedResult).toMatchObject({ credits: initialGameState.credits, commodities: initialGameState.commodities, notice: 'Недостаточно товара в трюме' })
  })

  it('rejects an unknown commodity without changing assets', () => {
    const result = gameReducer(initialGameState, { type: 'trade/buy', commodityId: 'unknown', quantity: 1 })
    expect(result.credits).toBe(initialGameState.credits)
    expect(result.commodities).toEqual(initialGameState.commodities)
    expect(result.notice).toBe('Укажите целое количество больше нуля')
  })

  it('rejects credit overflow during applyTrade without partial changes', () => {
    const state = {
      ...initialGameState,
      credits: Number.MAX_VALUE,
      commodities: [{ ...initialGameState.commodities[0], sellPrice: Number.MAX_VALUE, owned: 2 }, ...initialGameState.commodities.slice(1)],
    }
    const result = applyTrade(state, 'sell', 'food', 2)
    expect(result.credits).toBe(state.credits)
    expect(result.commodities).toEqual(state.commodities)
    expect(result.notice).toBe('Недопустимые числовые значения сделки')
  })

  it('rejects unsafe credit arithmetic when all source fields are safe integers', () => {
    const state = {
      ...initialGameState,
      credits: Number.MAX_SAFE_INTEGER,
      commodities: [{ ...initialGameState.commodities[0], sellPrice: Number.MAX_SAFE_INTEGER, owned: 2 }, ...initialGameState.commodities.slice(1)],
    }
    const result = applyTrade(state, 'sell', 'food', 2)
    expect(result.credits).toBe(state.credits)
    expect(result.commodities).toEqual(state.commodities)
    expect(result.notice).toBe('Недопустимые числовые значения сделки')
  })

  it('rejects stock overflow without changing credits or commodities', () => {
    const state = {
      ...initialGameState,
      commodities: [{ ...initialGameState.commodities[0], stock: Number.MAX_SAFE_INTEGER, owned: 1 }, ...initialGameState.commodities.slice(1)],
    }
    const result = gameReducer(state, { type: 'trade/sell', commodityId: 'food', quantity: 1 })
    expect(result.credits).toBe(state.credits)
    expect(result.commodities).toEqual(state.commodities)
    expect(result.notice).toBe('Недопустимые числовые значения сделки')
  })

  it('rejects huge finite stock, owned, and quantity without arithmetic or partial changes', () => {
    const state = {
      ...initialGameState,
      commodities: [{ ...initialGameState.commodities[0], stock: Number.MAX_VALUE, owned: 1e292 }, ...initialGameState.commodities.slice(1)],
    }
    const result = applyTrade(state, 'sell', 'food', 1e292)
    expect(result.credits).toBe(state.credits)
    expect(result.commodities).toEqual(state.commodities)
    expect(result.notice).toBe('Укажите целое количество больше нуля')
  })

  it('rejects unsafe existing numeric fields without mutation', () => {
    const infiniteCredits = { ...initialGameState, credits: Number.POSITIVE_INFINITY }
    const creditResult = applyTrade(infiniteCredits, 'buy', 'food', 1)
    expect(creditResult.credits).toBe(infiniteCredits.credits)
    expect(creditResult.commodities).toEqual(infiniteCredits.commodities)
    expect(creditResult.notice).toBe('Недопустимые числовые значения сделки')

    const negativeOwned = {
      ...initialGameState,
      commodities: [{ ...initialGameState.commodities[0], owned: -1 }, ...initialGameState.commodities.slice(1)],
    }
    const ownedResult = applyTrade(negativeOwned, 'buy', 'food', 1)
    expect(ownedResult.credits).toBe(negativeOwned.credits)
    expect(ownedResult.commodities).toEqual(negativeOwned.commodities)
    expect(ownedResult.notice).toBe('Недопустимые числовые значения сделки')
  })

  it('accepts exact stock, owned, and remaining-capacity boundaries', () => {
    const stockResult = gameReducer(initialGameState, { type: 'trade/buy', commodityId: 'food', quantity: 20 })
    expect(stockResult.commodities[0]).toMatchObject({ stock: 0, owned: 26 })
    expect(stockResult.credits).toBe(initialGameState.credits - 800)

    const ownedResult = gameReducer(initialGameState, { type: 'trade/sell', commodityId: 'food', quantity: 6 })
    expect(ownedResult.commodities[0]).toMatchObject({ stock: 26, owned: 0 })
    expect(ownedResult.credits).toBe(initialGameState.credits + 144)

    const capacityState = { ...initialGameState, cargoCapacity: 13 }
    const capacityResult = gameReducer(capacityState, { type: 'trade/buy', commodityId: 'food', quantity: 1 })
    expect(cargoUsed(capacityResult)).toBe(13)
    expect(capacityResult.commodities[0]).toMatchObject({ stock: 19, owned: 7 })

    const overCapacity = gameReducer(capacityState, { type: 'trade/buy', commodityId: 'food', quantity: 2 })
    expect(overCapacity.credits).toBe(capacityState.credits)
    expect(overCapacity.commodities).toEqual(capacityState.commodities)
    expect(overCapacity.notice).toBe('Недостаточно места в трюме')
  })
})
