import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import type { RenderSnapshot } from './renderContract'
import { snapshotToGameState } from './snapshotMapper'

const snapshot: RenderSnapshot = {
  schemaVersion: 1,
  type: 'SNAPSHOT',
  sequence: 7,
  tick: 42,
  systemId: 'sol',
  ships: [
    {
      id: 'player', player: true, position: { x: 100, y: 200 }, heading: 0, speed: 240,
      hullHp: 75, maxHullHp: 100, modelId: 'ranger_mk2', shieldReductionPercent: 25,
      autopilotTarget: { x: 400, y: 200 },
      weapons: [{ slotIndex: 0, moduleId: 'laser_mk1', damage: 12, range: 900, initiative: 8, damageType: 'ENERGY' }],
      modules: [{ slotIndex: 0, moduleId: 'laser_mk1', enabled: true, energyAllocation: 2 }],
    },
    {
      id: 'pirate', player: false, position: { x: 500, y: 200 }, heading: 180, speed: 0,
      hullHp: 31, maxHullHp: 64, modelId: 'pirate_mk1',
    },
  ],
  bodies: [
    { id: 'earth', kind: 'PLANET', position: { x: 400, y: 200 }, radius: 80, modelId: 'habitable' },
    { id: 'station', kind: 'STATION', position: { x: 100, y: 500 }, radius: 40, modelId: 'station' },
  ],
  jumpPoints: [{ id: 'jump-vega', targetSystemId: 'vega', position: { x: 100, y: 200 }, radius: 50 }],
  combat: { turnNumber: 3, sharedTargetId: 'pirate', weaponTargets: [{ slotIndex: 0, targetId: 'pirate' }] },
  location: {
    kind: 'SPACE',
    landableTargetIds: ['earth'],
    pendingLanding: { targetId: 'earth', requestTick: 40 },
    facilities: [{ id: 'market-earth', name: 'Рынок Земли', kind: 'MARKET' }],
  },
  interaction: {
    credits: 900,
    player: {
      playerId: 'player-1',
      name: 'Рейнджер',
      reputation: { rangers: 25, pirates: -15 },
    },
    market: {
      offers: [
        { templateId: 'food', kind: 'ITEM', price: 40, ownedCount: 6, canBuy: true, stock: 20, sellPrice: 24 },
        { templateId: 'laser_mk2', kind: 'MODULE', price: 1200, ownedCount: 0, canBuy: true, stock: null, sellPrice: 700 },
      ],
    },
  },
}

describe('snapshotToGameState', () => {
  it('maps real world targets, combat, route and market without demo results', () => {
    const state = snapshotToGameState(snapshot, initialGameState)

    expect(state.runtime).toBe('live')
    expect(state.shipName).toBe('Ranger Mk2')
    expect(state.hull).toBe(75)
    expect(state.damageReduction).toBe(25)
    expect(state.credits).toBe(900)
    expect(state.turn).toBe(3)
    expect(state.inCombat).toBe(true)

    const earth = state.targets.find((target) => target.id === 'earth')
    expect(earth).toMatchObject({ worldX: 400, worldY: 200, canLand: true })
    expect(state.targets.find((target) => target.id === 'jump-vega')).toMatchObject({ canJump: true, destinationSystem: 'vega' })
    expect(state.targetHull.pirate).toBe(31)
    expect(state.weapons[0]).toMatchObject({ moduleId: 'laser_mk1', targetId: 'pirate' })
    expect(state.route).toMatchObject({ targetId: 'earth', external: true, daysRemaining: 0 })
    expect(state.pendingLandingTargetId).toBe('earth')
    expect(state.marketOffers).toHaveLength(2)
    expect(state.commodities).toEqual([
      expect.objectContaining({ id: 'food', stock: 20, owned: 6, sellPrice: 24 }),
    ])
    expect(state.marketOffers?.[1].stock).toBe(Number.MAX_SAFE_INTEGER)
    expect(state.modules[0]).toMatchObject({ slotIndex: 0, enabled: true, energyAllocation: 2 })
    expect(state.installedModules).toEqual({ 'slot-0': 'laser_mk1' })
  })

  it('maps the live player profile and clears it when the server omits it', () => {
    const mapped = snapshotToGameState(snapshot, initialGameState)
    expect(mapped.player).toEqual({
      id: 'player-1',
      name: 'Рейнджер',
      reputation: { rangers: 25, pirates: -15 },
    })

    const withoutProfile = snapshotToGameState({
      ...snapshot,
      interaction: { ...snapshot.interaction!, player: undefined },
    }, initialGameState)
    expect(withoutProfile.player).toBeNull()
  })

  it('maps authoritative inventory and connected trade partners', () => {
    const state = snapshotToGameState({
      ...snapshot,
      interaction: {
        ...snapshot.interaction!,
        inventory: [{ templateId: 'iron', count: 5 }],
        tradePartners: [{ playerId: 'player-2', name: 'Мира', reputation: {} }],
      },
    }, initialGameState)

    expect(state.inventory).toEqual([{ templateId: 'iron', name: 'Iron', count: 5 }])
    expect(state.tradePartners).toEqual([{ id: 'player-2', name: 'Мира', reputation: {} }])
  })

  it('uses facility identity for the planet screen', () => {
    const state = snapshotToGameState({
      ...snapshot,
      location: {
        ...snapshot.location,
        kind: 'FACILITY',
        planetId: 'earth',
        facilityId: 'market-earth',
      },
    }, initialGameState)

    expect(state.screen).toBe('planet')
    expect(state.currentFacilityId).toBe('market-earth')
    expect(state.locationName).toBe('Рынок Земли')
    expect(state.facilities).toEqual([{ id: 'market-earth', name: 'Рынок Земли', kind: 'MARKET' }])
  })

  it('reports a malformed snapshot instead of inventing a player', () => {
    const state = snapshotToGameState({ ...snapshot, ships: [] }, initialGameState)

    expect(state.runtime).toBe('live')
    expect(state.notice).toContain('не содержит корабль игрока')
    expect(state.shipName).toBe(initialGameState.shipName)
  })
})
