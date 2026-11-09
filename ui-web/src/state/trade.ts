import type { GameState } from '../types'

export type TradeSide = 'buy' | 'sell'
export const cargoUsed = (state: GameState) => state.commodities.reduce((sum, item) => sum + item.owned, 0) + state.cargoModules.length * 4

const numericError = 'Недопустимые числовые значения сделки'
const isSafeNonNegativeInteger = (value: number) => Number.isSafeInteger(value) && value >= 0

export function tradeError(state: GameState, side: TradeSide, id: string, quantity: number): string | null {
  const item = state.commodities.find((candidate) => candidate.id === id)
  if (!item || !Number.isSafeInteger(quantity) || quantity < 1) return 'Укажите целое количество больше нуля'

  const currentCargo = cargoUsed(state)
  const unitPrice = side === 'buy' ? item.price : item.sellPrice
  const validSourceValues = isSafeNonNegativeInteger(state.credits)
    && isSafeNonNegativeInteger(state.cargoCapacity)
    && isSafeNonNegativeInteger(currentCargo)
    && isSafeNonNegativeInteger(unitPrice)
    && isSafeNonNegativeInteger(item.stock)
    && isSafeNonNegativeInteger(item.owned)
    && state.commodities.every((candidate) => isSafeNonNegativeInteger(candidate.owned))
  if (!validSourceValues) return numericError

  if (side === 'buy' && item.stock < quantity) return 'Недостаточно товара на складе'
  if (side === 'sell' && item.owned < quantity) return 'Недостаточно товара в трюме'

  const total = unitPrice * quantity
  if (!isSafeNonNegativeInteger(total)) return numericError
  if (side === 'buy' && state.credits < total) return 'Недостаточно кредитов'

  const sign = side === 'buy' ? 1 : -1
  const nextCredits = state.credits - sign * total
  const nextStock = item.stock - sign * quantity
  const nextOwned = item.owned + sign * quantity
  const nextCargo = currentCargo + sign * quantity
  if (![nextCredits, nextStock, nextOwned, nextCargo].every(isSafeNonNegativeInteger)) return numericError
  if (side === 'buy' && nextCargo > state.cargoCapacity) return 'Недостаточно места в трюме'
  return null
}

export function applyTrade(state: GameState, side: TradeSide, id: string, quantity: number): GameState {
  const error = tradeError(state, side, id, quantity)
  if (error) return { ...state, notice: error }
  const item = state.commodities.find((candidate) => candidate.id === id)!
  const sign = side === 'buy' ? 1 : -1
  return { ...state,
    credits: state.credits - sign * (side === 'buy' ? item.price : item.sellPrice) * quantity,
    commodities: state.commodities.map((candidate) => candidate.id === id ? { ...candidate, stock: candidate.stock - sign * quantity, owned: candidate.owned + sign * quantity } : candidate),
    notice: `${side === 'buy' ? 'Куплено' : 'Продано'}: ${item.name} ×${quantity}`,
  }
}
