import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { gameReducer } from './gameReducer'

describe('navigation', () => {
  it('builds a local route and advances it only at end turn', () => {
    const routed = gameReducer(initialGameState, { type: 'route/set', targetId: 'earth' })
    expect(routed.route).toMatchObject({ targetId: 'earth', daysRemaining: 2, awaitingJump: false })
    expect(routed.turn).toBe(initialGameState.turn)
    const advanced = gameReducer(routed, { type: 'turn/end' })
    expect(advanced.route?.daysRemaining).toBe(1)
    expect(advanced.turn).toBe(initialGameState.turn + 1)
  })

  it('requires arrival at the jump point before a directed hyperjump', () => {
    const routed = gameReducer(initialGameState, { type: 'route/set', targetId: 'jump-vega' })
    const tooEarly = gameReducer(routed, { type: 'jump/perform' })
    expect(tooEarly.systemId).toBe('sol')
    const arrived = gameReducer(gameReducer(routed, { type: 'turn/end' }), { type: 'turn/end' })
    expect(arrived.route?.awaitingJump).toBe(true)
    const jumped = gameReducer(arrived, { type: 'jump/perform' })
    expect(jumped.systemId).toBe('vega')
    expect(jumped.fuel).toBe(initialGameState.fuel - 8)
    expect(jumped.route).toBeNull()
  })

  it('rejects a route that costs more fuel than available', () => {
    const lowFuel = { ...initialGameState, fuel: 3 }
    const routed = gameReducer(lowFuel, { type: 'route/set', targetId: 'jump-vega' })
    expect(routed.route).toBeNull()
    expect(routed.notice).toBe('Недостаточно топлива: требуется 8, доступно 3')
  })
})
