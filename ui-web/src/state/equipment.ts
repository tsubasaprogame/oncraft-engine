import type { GameState } from '../types'
import { cargoUsed } from './trade'

export const MODULE_CARGO_UNITS = 4
export const MODULE_CAPACITY_REASON = 'Недостаточно места в трюме: модуль занимает 4 ед.'

export function modulePurchaseError(state: GameState, moduleId: string): string | null {
  const module = state.modules.find((item) => item.id === moduleId)
  if (!module) return 'Модуль недоступен'
  if (module.stock < 1) return 'Нет на складе'
  if (state.credits < module.price) return `Недостаточно кредитов: требуется ${module.price} кр.`
  if (cargoUsed(state) + MODULE_CARGO_UNITS > state.cargoCapacity) return MODULE_CAPACITY_REASON
  return null
}
