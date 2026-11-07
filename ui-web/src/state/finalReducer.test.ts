import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { gameReducer } from './gameReducer'

describe('final reducer acceptance guards', () => {
  it('keeps a premature jump completely unchanged', () => {
    const routed = gameReducer(initialGameState, { type: 'route/set', targetId: 'jump-vega' })
    const result = gameReducer(routed, { type: 'jump/perform' })
    expect(result).toBe(routed)
    expect(result.systemId).toBe('sol')
    expect(result.fuel).toBe(initialGameState.fuel)
    expect(result.route).toEqual(routed.route)
  })

  it('never assigns or fires an empty weapon slot', () => {
    const assigned = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 4, targetId: 'pirate' })
    expect(assigned.weapons[4].targetId).toBeNull()
    const resolved = gameReducer(assigned, { type: 'turn/end' })
    expect(resolved.targetHull.pirate).toBe(initialGameState.targetHull.pirate)
  })

  it('supports bulk assignment, unassigned-only assignment and clear commands', () => {
    const initialTargets = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' })
    const unassigned = gameReducer(initialTargets, { type: 'weapon/assignAll', targetId: 'trader', onlyUnassigned: true })
    expect(unassigned.weapons.map((weapon) => weapon.targetId)).toEqual(['pirate', 'trader', 'trader', 'trader', null])

    const all = gameReducer(unassigned, { type: 'weapon/assignAll', targetId: 'pirate', onlyUnassigned: false })
    expect(all.weapons.map((weapon) => weapon.targetId)).toEqual(['pirate', 'pirate', 'pirate', 'pirate', null])

    const cleared = gameReducer(all, { type: 'weapon/clear', slotIndex: 2 })
    expect(cleared.weapons[2].targetId).toBeNull()
    expect(cleared.weapons[1].targetId).toBe('pirate')
    const clearedAll = gameReducer(cleared, { type: 'weapon/clearAll' })
    expect(clearedAll.weapons.every((weapon) => weapon.targetId === null)).toBe(true)
  })

  it('resolves combat and route countdown in the same turn', () => {
    const routed = gameReducer(initialGameState, { type: 'route/set', targetId: 'jump-vega' })
    const armed = gameReducer(routed, { type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' })
    const resolved = gameReducer(armed, { type: 'turn/end' })
    expect(resolved.turn).toBe(initialGameState.turn + 1)
    expect(resolved.targetHull.pirate).toBe(50)
    expect(resolved.route).toMatchObject({ daysRemaining: 1, awaitingJump: false })
  })
})
