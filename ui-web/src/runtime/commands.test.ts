import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import type { GameState } from '../types'
import { commandsForAction } from './commands'

const liveState: GameState = {
  ...initialGameState,
  runtime: 'live',
  targets: initialGameState.targets.map((target) => ({
    ...target,
    worldX: target.id === 'earth' ? 400 : 100,
    worldY: 200,
    canLand: target.id === 'earth',
    canJump: target.id === 'jump-vega',
  })),
  facilities: [{ id: 'market-earth', name: 'Рынок Земли', kind: 'MARKET' }],
  inCombat: false,
}

const ids = () => {
  let sequence = 0
  return () => `command-${++sequence}`
}

describe('commandsForAction', () => {
  it('sends both coordinates for autopilot and does not simulate movement locally', () => {
    const plan = commandsForAction({ type: 'route/set', targetId: 'earth' }, liveState, ids())

    expect(plan.applyLocally).toBe(false)
    expect(plan.commands).toEqual([
      { schemaVersion: 1, type: 'COMMAND', commandId: 'command-1', kind: 'SET_AUTOPILOT', x: 400, y: 200 },
    ])
  })

  it('uses the destination system for a hyperjump', () => {
    const plan = commandsForAction(
      { type: 'jump/perform' },
      { ...liveState, selectedTargetId: 'jump-vega' },
      ids(),
    )

    expect(plan.commands.map((command) => command.kind)).toEqual(['HYPERJUMP'])
    expect(plan.commands[0].targetId).toBe('vega')
  })

  it('requests and then completes landing as two real commands', () => {
    const request = commandsForAction({ type: 'screen/land' }, liveState, ids())
    const complete = commandsForAction(
      { type: 'screen/land' },
      { ...liveState, pendingLandingTargetId: 'earth' },
      ids(),
    )

    expect(request.commands[0]).toMatchObject({ kind: 'REQUEST_LANDING', targetId: 'earth' })
    expect(complete.commands[0]).toMatchObject({ kind: 'COMPLETE_LANDING', targetId: 'earth' })
  })

  it('starts combat before assigning the first weapon', () => {
    const plan = commandsForAction(
      { type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' },
      liveState,
      ids(),
    )

    expect(plan.commands.map((command) => command.kind)).toEqual(['START_COMBAT', 'SET_WEAPON_TARGET'])
    expect(plan.commands[1]).toMatchObject({ slotIndex: 0, targetId: 'pirate' })
  })

  it('sends market purchases and sales with positive quantities', () => {
    const buy = commandsForAction({ type: 'trade/buy', commodityId: 'food', quantity: 3 }, liveState, ids())
    const sell = commandsForAction({ type: 'trade/sell', commodityId: 'food', quantity: 2 }, liveState, ids())
    const invalid = commandsForAction({ type: 'trade/buy', commodityId: 'food', quantity: 0 }, liveState, ids())

    expect(buy.commands[0]).toMatchObject({ kind: 'BUY_MARKET_ITEM', targetId: 'food', quantity: 3 })
    expect(sell.commands[0]).toMatchObject({ kind: 'SELL_MARKET_ITEM', targetId: 'food', quantity: 2 })
    expect(invalid.commands).toEqual([])
    expect(invalid.notice).toContain('больше нуля')
  })

  it('builds an authoritative item transfer without changing local inventory', () => {
    const plan = commandsForAction(
      { type: 'inventory/transfer', recipientId: 'player-2', templateId: 'iron', quantity: 2 },
      liveState,
      ids(),
    )
    const invalid = commandsForAction(
      { type: 'inventory/transfer', recipientId: 'player-2', templateId: 'iron', quantity: 0 },
      liveState,
      ids(),
    )

    expect(plan.applyLocally).toBe(false)
    expect(plan.commands).toEqual([
      {
        schemaVersion: 1,
        type: 'COMMAND',
        commandId: 'command-1',
        kind: 'TRANSFER_ITEM',
        targetId: 'player-2',
        choiceId: 'iron',
        quantity: 2,
      },
    ])
    expect(invalid.commands).toEqual([])
    expect(invalid.notice).toContain('больше нуля')
  })

  it('leaves a facility before takeoff', () => {
    const plan = commandsForAction(
      { type: 'screen/takeoff' },
      { ...liveState, currentFacilityId: 'market-earth' },
      ids(),
    )

    expect(plan.commands.map((command) => command.kind)).toEqual(['LEAVE_FACILITY', 'TAKEOFF'])
  })

  it('rejects unsupported mutations instead of changing demo state', () => {
    const clear = commandsForAction({ type: 'route/clear' }, liveState, ids())
    const install = commandsForAction({ type: 'module/install', moduleId: 'laser_mk2', slotId: 'weapon-1' }, liveState, ids())

    expect(clear).toMatchObject({ applyLocally: false, commands: [] })
    expect(clear.notice).toContain('Отмена автопилота')
    expect(install).toMatchObject({ applyLocally: false, commands: [] })
    expect(install.notice).toContain('Установка модулей')
  })
})
