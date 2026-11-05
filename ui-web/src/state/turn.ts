import { targetInSystem } from '../data/demo'
import type { GameState } from '../types'
import { isCombatTarget, isTargetDestroyed } from './combat'

export function resolveTurn(state: GameState): GameState {
  const targetHull = { ...state.targetHull }
  let notice = state.notice
  for (const weapon of state.weapons) {
    if (!weapon.moduleId || !weapon.targetId) continue
    const target = targetInSystem(state.systemId, weapon.targetId, state.targets)
    if (!target || !isCombatTarget(target)) continue
    if (isTargetDestroyed({ ...state, targetHull }, target.id) || target.distance > weapon.range) continue
    targetHull[weapon.targetId] = Math.max(0, (targetHull[weapon.targetId] ?? target.maxHull) - weapon.damage)
    if (targetHull[weapon.targetId] === 0) notice = `Цель уничтожена: ${target.name}`
  }
  const weapons = state.weapons.map((weapon) => weapon.targetId && targetHull[weapon.targetId] === 0 ? { ...weapon, targetId: null } : weapon)
  const selectedTargetId = state.selectedTargetId && targetHull[state.selectedTargetId] === 0 ? null : state.selectedTargetId
  const progressed = { ...state, turn: state.turn + 1, targetHull, weapons, selectedTargetId, notice }
  if (!state.route) return progressed
  const daysRemaining = Math.max(0, state.route.daysRemaining - 1)
  return {
    ...progressed,
    route: { ...state.route, daysRemaining, awaitingJump: daysRemaining === 0 && state.route.destinationSystem !== null },
  }
}
