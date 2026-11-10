import { useEffect, useState } from 'react'

export interface InterfacePreferences {
  scale: 90 | 100 | 110 | 125
  hints: boolean
  reducedMotion: boolean
  brightness: number
}

const defaults: InterfacePreferences = { scale: 100, hints: true, reducedMotion: false, brightness: 100 }
const STORAGE_KEY = 'oncraft-ui-preferences:v1'

const load = (): InterfacePreferences => {
  try {
    const value = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '{}') as Partial<InterfacePreferences>
    return {
      scale: [90, 100, 110, 125].includes(value.scale ?? 100) ? (value.scale ?? 100) as InterfacePreferences['scale'] : 100,
      hints: typeof value.hints === 'boolean' ? value.hints : true,
      reducedMotion: typeof value.reducedMotion === 'boolean' ? value.reducedMotion : false,
      brightness: typeof value.brightness === 'number' ? Math.min(130, Math.max(70, value.brightness)) : 100,
    }
  } catch {
    return defaults
  }
}

export function useInterfacePreferences() {
  const [preferences, setPreferences] = useState<InterfacePreferences>(load)
  useEffect(() => {
    try { window.localStorage.setItem(STORAGE_KEY, JSON.stringify(preferences)) } catch { /* Preferences remain valid for this session */ }
  }, [preferences])
  const update = <Key extends keyof InterfacePreferences>(key: Key, value: InterfacePreferences[Key]) => {
    setPreferences((current) => ({ ...current, [key]: value }))
  }
  return { preferences, update }
}
