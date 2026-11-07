import type { SpaceTarget } from '../types'

export interface ScanResult {
  status: 'success' | 'blocked'
  requiredPower: number
  reason: string | null
  modules: string[]
  cargo: string[]
}

export function scanTarget(scannerPower: number, target: SpaceTarget): ScanResult {
  if (!target.inRadar) return { status: 'blocked', requiredPower: target.scanDefense, reason: 'Цель вне радиуса радара', modules: [], cargo: [] }
  if (scannerPower < target.scanDefense) return { status: 'blocked', requiredPower: target.scanDefense, reason: `Мощность сканера ${scannerPower} ниже защиты цели ${target.scanDefense}`, modules: [], cargo: [] }
  return { status: 'success', requiredPower: target.scanDefense, reason: null, modules: target.modules, cargo: target.cargo }
}
