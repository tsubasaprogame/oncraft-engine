import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { gameReducer } from './gameReducer'

describe('weapons', () => {
  it('keeps independent targets and fires only at end turn', () => {
    const laser = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' })
    const both = gameReducer(laser, { type: 'weapon/assign', slotIndex: 1, targetId: 'trader' })
    expect(both.weapons[0].targetId).toBe('pirate')
    expect(both.weapons[1].targetId).toBe('trader')
    expect(both.targetHull).toEqual(initialGameState.targetHull)
    const resolved = gameReducer(both, { type: 'turn/end' })
    expect(resolved.targetHull.pirate).toBe(50)
    expect(resolved.targetHull.trader).toBe(72)
  })

  it('does not fire an empty or out-of-range slot', () => {
    const assigned = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 3, targetId: 'trader' })
    const resolved = gameReducer(assigned, { type: 'turn/end' })
    expect(resolved.targetHull.trader).toBe(100)
  })
})
