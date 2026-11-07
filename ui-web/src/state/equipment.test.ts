import { describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { gameReducer } from './gameReducer'

describe('equipment', () => {
  it('moves a purchased module to cargo and installs it manually', () => {
    const bought = gameReducer(initialGameState, { type: 'module/buy', moduleId: 'scanner-mk2' })
    expect(bought.credits).toBe(initialGameState.credits - 1800)
    expect(bought.cargoModules).toContain('scanner-mk2')
    expect(bought.installedModules.scanner).toBe('scanner-mk1')
    const installed = gameReducer(bought, { type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
    expect(installed.cargoModules).toContain('scanner-mk1')
    expect(installed.cargoModules).not.toContain('scanner-mk2')
    expect(installed.installedModules.scanner).toBe('scanner-mk2')
    expect(installed.scannerPower).toBe(72)
  })

  it('removes exactly one copy when installing one of two purchased modules', () => {
    const stocked = {
      ...initialGameState,
      modules: initialGameState.modules.map((module) => module.id === 'scanner-mk2' ? { ...module, stock: 2 } : module),
    }
    const boughtOnce = gameReducer(stocked, { type: 'module/buy', moduleId: 'scanner-mk2' })
    const boughtTwice = gameReducer(boughtOnce, { type: 'module/buy', moduleId: 'scanner-mk2' })
    expect(boughtTwice.cargoModules).toEqual(['scanner-mk2', 'scanner-mk2'])

    const installed = gameReducer(boughtTwice, { type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
    expect(installed.cargoModules).toEqual(['scanner-mk2', 'scanner-mk1'])
    expect(installed.cargoModules.filter((id) => id === 'scanner-mk2')).toHaveLength(1)
    expect(installed.installedModules.scanner).toBe('scanner-mk2')
    expect(installed.scannerPower).toBe(72)
  })

  it('rejects an unknown slot without changing cargo, installed modules, or scanner power', () => {
    const state = { ...initialGameState, cargoModules: ['scanner-mk2'] }
    const result = gameReducer(state, { type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner-fake' })
    expect(result).toEqual({ ...state, notice: 'Модуль несовместим с выбранным слотом' })
    expect(result.cargoModules).toEqual(['scanner-mk2'])
    expect(result.installedModules).not.toHaveProperty('scanner-fake')
    expect(result.scannerPower).toBe(55)
  })

  it('rejects an incompatible slot without changing state except the notice', () => {
    const state = { ...initialGameState, cargoModules: ['scanner-mk2'] }
    const result = gameReducer(state, { type: 'module/install', moduleId: 'scanner-mk2', slotId: 'weapon-1' })
    expect(result).toEqual({ ...state, notice: 'Модуль несовместим с выбранным слотом' })
    expect(result.cargoModules).toEqual(['scanner-mk2'])
    expect(result.installedModules['weapon-1']).toBe('laser-mk2')
    expect(result.scannerPower).toBe(55)
  })

  it('rejects a module absent from cargo without changing state except the notice', () => {
    const result = gameReducer(initialGameState, { type: 'module/install', moduleId: 'scanner-mk2', slotId: 'scanner' })
    expect(result).toEqual({ ...initialGameState, notice: 'Модуль несовместим с выбранным слотом' })
    expect(result.cargoModules).toEqual([])
    expect(result.installedModules.scanner).toBe('scanner-mk1')
    expect(result.scannerPower).toBe(55)
  })
})
