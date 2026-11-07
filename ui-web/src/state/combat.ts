import type { GameState, SpaceTarget, TargetId } from '../types'

export const CROSS_SYSTEM_REASON = 'Цель недоступна в текущей системе'
export const NON_COMBAT_REASON = 'Боевая цель недоступна: выберите корабль'
export const DESTROYED_REASON = 'Цель уничтожена и недоступна для атаки'
export const EMPTY_SLOT_REASON = 'Пустой слот: установите оружие перед назначением цели'

export const isCombatTarget = (target: SpaceTarget | null | undefined) => target?.targetType === 'ship'
export const isTargetDestroyed = (state: GameState, targetId: TargetId) => (state.targetHull[targetId] ?? 100) <= 0

export function combatTargetError(state: GameState, target: SpaceTarget | null): string | null {
  if (!target) return CROSS_SYSTEM_REASON
  if (!isCombatTarget(target)) return NON_COMBAT_REASON
  if (isTargetDestroyed(state, target.id)) return DESTROYED_REASON
  return null
}
