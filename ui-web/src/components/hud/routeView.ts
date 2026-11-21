import { targetInSystem } from '../../data/demo'
import type { GameState } from '../../types'

/** Маршрут выбранной цели — общий хелпер для обоих экранов. */
export function routeView(state: GameState) {
  if (!state.route) return null
  const target = targetInSystem(state.systemId, state.route.targetId, state.targets)
  return {
    name: target?.name ?? null,
    targetId: state.route.targetId,
    external: Boolean(state.route.external),
    daysRemaining: state.route.daysRemaining,
  }
}
