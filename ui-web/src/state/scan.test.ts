import { describe, expect, it } from 'vitest'
import { demoTargets } from '../data/demo'
import { scanTarget } from './scan'

describe('scanTarget', () => {
  it('reveals modules and cargo when scanner power is sufficient', () => {
    const result = scanTarget(55, demoTargets.find((target) => target.id === 'trader')!)
    expect(result.status).toBe('success')
    expect(result.modules).toContain('Сканер MK I')
    expect(result.cargo).toContain('Медицина ×4')
  })

  it('explains insufficient power', () => {
    const result = scanTarget(55, demoTargets.find((target) => target.id === 'pirate')!)
    expect(result).toMatchObject({ status: 'blocked', requiredPower: 72, reason: 'Мощность сканера 55 ниже защиты цели 72' })
  })

  it('explains when the target is outside radar range', () => {
    const trader = demoTargets.find((target) => target.id === 'trader')!
    const result = scanTarget(55, { ...trader, inRadar: false })
    expect(result).toEqual({
      status: 'blocked',
      requiredPower: 28,
      reason: 'Цель вне радиуса радара',
      modules: [],
      cargo: [],
    })
  })
})
