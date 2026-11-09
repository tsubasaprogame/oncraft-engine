import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import type { GameState, RouteState } from '../types'
import { gameReducer } from './gameReducer'
import { cargoUsed } from './trade'

const CAPACITY_REASON = 'Недостаточно места в трюме: модуль занимает 4 ед.'
const CROSS_SYSTEM_REASON = 'Цель недоступна в текущей системе'
const CURRENT_SYSTEM_JUMP_REASON = 'Прыжок в текущую систему недоступен'
const NON_COMBAT_REASON = 'Боевая цель недоступна: выберите корабль'
const DESTROYED_REASON = 'Цель уничтожена и недоступна для атаки'
const EMPTY_SLOT_REASON = 'Пустой слот: установите оружие перед назначением цели'

function route(targetId: RouteState['targetId'], daysRemaining = 0): RouteState {
  return {
    targetId,
    destinationSystem: targetId === 'jump-vega' ? 'vega' : null,
    daysRemaining,
    fuelCost: targetId === 'jump-vega' ? 8 : 0,
    awaitingJump: targetId === 'jump-vega' && daysRemaining === 0,
  }
}

function cargoState(owned: number): GameState {
  return {
    ...initialGameState,
    cargoModules: [],
    commodities: initialGameState.commodities.map((item) => ({ ...item, owned: item.id === 'food' ? owned : 0 })),
  }
}

function jumpToVega(state: GameState = initialGameState): GameState {
  const routed = gameReducer(state, { type: 'route/set', targetId: 'jump-vega' })
  const arrived = gameReducer(gameReducer(routed, { type: 'turn/end' }), { type: 'turn/end' })
  return gameReducer(arrived, { type: 'jump/perform' })
}

describe('final wave equipment invariants', () => {
  it('synchronizes an installed weapon with the combat resolver and swaps cargo atomically', () => {
    const state = { ...initialGameState, cargoModules: ['laser-mk3'] }
    const installed = gameReducer(state, { type: 'module/install', moduleId: 'laser-mk3', slotId: 'weapon-2' })

    expect(installed.weapons[1]).toMatchObject({
      moduleId: 'laser-mk3', name: 'Лазер MK III', damage: 22, range: 1500, initiative: 9, damageType: 'energy', targetId: null,
    })
    expect(installed.installedModules['weapon-2']).toBe('laser-mk3')
    expect(installed.cargoModules).toContain('missile-mk1')
    expect(installed.cargoModules).not.toContain('laser-mk3')
  })

  it('updates shared ship speed when installing engine MK III', () => {
    const state = { ...initialGameState, cargoModules: ['engine-mk3'] }
    const installed = gameReducer(state, { type: 'module/install', moduleId: 'engine-mk3', slotId: 'engine' })

    expect(installed.shipSpeed).toBe(320)
    expect(installed.cargoModules).toContain('engine-mk2')
    expect(installed.cargoModules).not.toContain('engine-mk3')
  })

  it('rejects a module at full cargo without changing credits, stock, or cargo', () => {
    const state = cargoState(42)
    expect(cargoUsed(state)).toBe(42)
    const result = gameReducer(state, { type: 'module/buy', moduleId: 'scanner-mk2' })

    expect(result).toEqual({ ...state, notice: CAPACITY_REASON })
    expect(result.credits).toBe(state.credits)
    expect(result.modules).toEqual(state.modules)
    expect(result.cargoModules).toEqual(state.cargoModules)
  })

  it('allows a module when exactly four cargo units remain', () => {
    const state = cargoState(38)
    expect(cargoUsed(state)).toBe(38)
    const result = gameReducer(state, { type: 'module/buy', moduleId: 'scanner-mk2' })

    expect(result.notice).toBe('Сканер MK II перемещён в трюм')
    expect(cargoUsed(result)).toBe(42)
    expect(result.credits).toBe(state.credits - 1800)
    expect(result.cargoModules).toEqual(['scanner-mk2'])
  })
})

describe('final wave system boundary', () => {
  it('clears selection and stale assignments after a successful jump', () => {
    const assigned = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 0, targetId: 'pirate' })
    const jumped = jumpToVega(assigned)

    expect(jumped.systemId).toBe('vega')
    expect(jumped.selectedTargetId).toBeNull()
    expect(jumped.weapons.every((weapon) => weapon.targetId === null)).toBe(true)
  })

  it('rejects Sol routes and Earth landing after arriving in Vega', () => {
    const jumped = jumpToVega()
    const routed = gameReducer(jumped, { type: 'route/set', targetId: 'earth' })
    expect(routed.route).toBeNull()
    expect(routed.notice).toBe(CROSS_SYSTEM_REASON)

    const landed = gameReducer({ ...jumped, selectedTargetId: 'earth', route: route('earth') }, { type: 'screen/land' })
    expect(landed.screen).toBe('space')
    expect(landed.notice).toBe(CROSS_SYSTEM_REASON)
  })

  it('rejects routing and jumping to the current Vega system', () => {
    const jumped = jumpToVega()
    const routed = gameReducer(jumped, { type: 'route/set', targetId: 'jump-vega' })
    expect(routed.notice).toBe(CURRENT_SYSTEM_JUMP_REASON)
    expect(routed.route).toBeNull()

    const repeated = gameReducer({ ...jumped, route: route('jump-vega') }, { type: 'jump/perform' })
    expect(repeated.systemId).toBe('vega')
    expect(repeated.fuel).toBe(jumped.fuel)
    expect(repeated.notice).toBe(CURRENT_SYSTEM_JUMP_REASON)
  })

  it('does not damage old-system assignments after jumping', () => {
    const jumped = jumpToVega()
    const stale = {
      ...jumped,
      weapons: jumped.weapons.map((weapon, index) => index === 0 ? { ...weapon, targetId: 'pirate' as const } : weapon),
    }
    const resolved = gameReducer(stale, { type: 'turn/end' })

    expect(resolved.targetHull.pirate).toBe(64)
    expect(resolved.targetHull['vega-raider']).toBe(80)
  })

  it('validates actual arrival at a current-system planet in the reducer', () => {
    const result = gameReducer({ ...initialGameState, route: route('earth', 2) }, { type: 'screen/land' })

    expect(result.screen).toBe('space')
    expect(result.notice).toBe('Посадка недоступна: завершите маршрут к планете в текущей системе')
  })

  it('preserves an existing route when a replacement is rejected for low fuel', () => {
    const state = { ...initialGameState, fuel: 3, route: route('earth', 2) }
    const result = gameReducer(state, { type: 'route/set', targetId: 'jump-vega' })

    expect(result.route).toEqual(state.route)
    expect(result.notice).toBe('Недостаточно топлива: требуется 8, доступно 3')
  })
})

describe('final wave combat policy and lifecycle', () => {
  it('rejects non-combat assignment without changing weapons or hull', () => {
    const assigned = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 0, targetId: 'earth' })
    expect(assigned.weapons).toEqual(initialGameState.weapons)
    expect(assigned.targetHull).toEqual(initialGameState.targetHull)
    expect(assigned.notice).toBe(NON_COMBAT_REASON)

    const assignedAll = gameReducer(initialGameState, { type: 'weapon/assignAll', targetId: 'station', onlyUnassigned: false })
    expect(assignedAll.weapons).toEqual(initialGameState.weapons)
    expect(assignedAll.notice).toBe(NON_COMBAT_REASON)
  })

  it('explains an empty slot assignment without creating a target', () => {
    const result = gameReducer(initialGameState, { type: 'weapon/assign', slotIndex: 4, targetId: 'pirate' })

    expect(result.weapons).toEqual(initialGameState.weapons)
    expect(result.targetHull).toEqual(initialGameState.targetHull)
    expect(result.notice).toBe(EMPTY_SLOT_REASON)
  })

  it('clears a destroyed ship, its assignments, and further combat selection', () => {
    const lethalState = {
      ...initialGameState,
      selectedTargetId: 'pirate' as const,
      targetHull: { ...initialGameState.targetHull, pirate: 14 },
      weapons: initialGameState.weapons.map((weapon, index) => index < 2 ? { ...weapon, targetId: 'pirate' as const } : weapon),
    }
    const destroyed = gameReducer(lethalState, { type: 'turn/end' })

    expect(destroyed.targetHull.pirate).toBe(0)
    expect(destroyed.selectedTargetId).toBeNull()
    expect(destroyed.weapons.every((weapon) => weapon.targetId !== 'pirate')).toBe(true)
    expect(destroyed.notice).toBe('Цель уничтожена: Ржавый')

    const assigned = gameReducer(destroyed, { type: 'weapon/assign', slotIndex: 1, targetId: 'pirate' })
    expect(assigned.weapons).toEqual(destroyed.weapons)
    expect(assigned.notice).toBe(DESTROYED_REASON)
    const selected = gameReducer(destroyed, { type: 'target/select', targetId: 'pirate' })
    expect(selected.selectedTargetId).toBeNull()
    expect(selected.notice).toBe(DESTROYED_REASON)

    const resolved = gameReducer(assigned, { type: 'turn/end' })
    expect(resolved.targetHull.pirate).toBe(0)
  })
})
