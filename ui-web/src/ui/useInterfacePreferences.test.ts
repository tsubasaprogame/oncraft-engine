import { renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { useInterfacePreferences } from './useInterfacePreferences'

afterEach(() => window.localStorage.clear())

describe('interface preferences', () => {
  it('uses numeric defaults when no preferences are stored', () => {
    const { result } = renderHook(() => useInterfacePreferences())
    expect(result.current.preferences.scale).toBe(100)
    expect(result.current.preferences.brightness).toBe(100)
  })
})
