(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8UISettings = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const STORAGE_KEY = 'oncraft.b8.ui-overrides.v1'
  const FORBIDDEN = new Set(['__proto__', 'prototype', 'constructor'])
  const clone = value => value === undefined ? undefined : JSON.parse(JSON.stringify(value))
  const plain = value => value !== null && typeof value === 'object' && !Array.isArray(value)

  function assertSafe(value, path = 'settings') {
    if (!plain(value)) throw new Error(`${path} must be an object`)
    for (const key of Object.keys(value)) if (FORBIDDEN.has(key)) throw new Error(`${path}.${key} is forbidden`)
  }

  function assertKnownValue(previous, value, path) {
    if (Array.isArray(previous)) {
      if (!Array.isArray(value)) throw new Error(`${path} must be an array`)
      return
    }
    if (plain(previous)) {
      assertSafe(value, path)
      return
    }
    if (typeof value !== typeof previous) throw new Error(`${path} must be ${typeof previous}`)
    if (typeof value === 'number' && !Number.isFinite(value)) throw new Error(`${path} must be finite`)
    if (typeof value === 'string' && value.length > 300) throw new Error(`${path} is too long`)
  }

  function mergeKnown(base, patch, path = 'overrides') {
    assertSafe(base, `${path}.base`)
    assertSafe(patch, path)
    const result = clone(base)
    for (const [key, value] of Object.entries(patch)) {
      if (FORBIDDEN.has(key) || !Object.hasOwn(base, key)) throw new Error(`${path}.${key} is unknown`)
      const previous = base[key]
      assertKnownValue(previous, value, `${path}.${key}`)
      if (Array.isArray(previous)) result[key] = clone(value)
      else if (plain(previous)) result[key] = mergeKnown(previous, value, `${path}.${key}`)
      else result[key] = value
    }
    return result
  }

  function mergeOverrides(base, current, patch, path = 'overrides') {
    assertSafe(current, `${path}.current`)
    assertSafe(patch, path)
    const result = clone(current)
    for (const [key, value] of Object.entries(patch)) {
      if (FORBIDDEN.has(key) || !Object.hasOwn(base, key)) throw new Error(`${path}.${key} is unknown`)
      const previous = base[key]
      assertKnownValue(previous, value, `${path}.${key}`)
      if (Array.isArray(previous)) result[key] = clone(value)
      else if (plain(previous)) result[key] = mergeOverrides(previous, plain(result[key]) ? result[key] : {}, value, `${path}.${key}`)
      else result[key] = value
    }
    return result
  }

  function textAt(text, path) {
    const [group, key] = String(path).split('.')
    return group && key && text[group] && typeof text[group][key] === 'string' ? text[group][key] : null
  }

  function validateObjects(objects, text) {
    if (!Array.isArray(objects) || objects.length === 0 || objects.length > 50) throw new Error('spaceObjects must contain 1..50 items')
    const ids = new Set()
    for (const object of objects) {
      assertSafe(object, 'spaceObject')
      const allowed = ['id', 'type', 'labelKey', 'kindKey', 'distanceKm', 'position', 'action', 'hull', 'maxHull']
      for (const key of Object.keys(object)) if (!allowed.includes(key)) throw new Error(`spaceObject.${key} is unknown`)
      if (!/^[a-z0-9-]+$/.test(object.id) || ids.has(object.id)) throw new Error(`invalid or duplicate id ${object.id}`)
      ids.add(object.id)
      if (!['planet', 'trader', 'patrol'].includes(object.type)) throw new Error(`unsupported type ${object.type}`)
      if (object.action !== 'select-space-target') throw new Error(`unsupported action ${object.action}`)
      if (!textAt(text, object.labelKey) || !textAt(text, object.kindKey)) throw new Error(`missing text for ${object.id}`)
      for (const key of ['distanceKm', 'hull', 'maxHull']) if (!Number.isFinite(object[key]) || object[key] < 0) throw new Error(`${object.id}.${key} must be non-negative`)
      if (object.type !== 'planet' && (object.maxHull <= 0 || object.hull > object.maxHull)) throw new Error(`${object.id} hull must fit 0..maxHull`)
      assertSafe(object.position, `${object.id}.position`)
      if (Object.keys(object.position).some(key => !['x', 'y'].includes(key)) || !Number.isFinite(object.position.x) || !Number.isFinite(object.position.y)) throw new Error(`${object.id}.position is invalid`)
    }
  }

  function validateRanges(config) {
    const ranges = [
      ['space', 'enterDurationMs', 0, 5000],
      ['city', 'dockGap', 0, 40],
      ['bar', 'socialDialogueHeight', 120, 400],
      ['government', 'socialDialogueHeight', 120, 400],
    ]
    for (const [mode, key, min, max] of ranges) {
      const value = config.modes[mode][key]
      if (!Number.isFinite(value) || value < min || value > max) throw new Error(`${mode}.${key} outside ${min}..${max}`)
    }
  }

  function validateAppearance(config) {
    const { frame, motion } = config.appearance
    if (!['auto', ...Object.keys(config.hudMaterials)].includes(frame)) throw new Error(`unknown appearance.frame ${frame}`)
    if (!['auto', ...Object.keys(config.motionPresets)].includes(motion)) throw new Error(`unknown appearance.motion ${motion}`)
  }

  function effective(config, overrides) {
    const base = { modes: config.modes, text: config.text, content: config.content, appearance: config.appearance }
    const merged = mergeKnown(base, overrides)
    const modes = Object.fromEntries(Object.entries(merged.modes).map(([id, mode]) => [id, { ...clone(config.defaults), ...mode }]))
    const result = { ...clone(config), ...merged, modes }
    validateObjects(result.content.spaceObjects, result.text)
    validateRanges(result)
    validateAppearance(result)
    return result
  }

  function defaultStorage() {
    try { return globalThis.localStorage || null } catch { return null }
  }

  function createSettings(input) {
    const { config, paletteStore, onChange = () => {} } = input
    const storage = Object.hasOwn(input, 'storage') ? input.storage : defaultStorage()
    function loadOverrides() {
      if (!storage) return {}
      try {
        const payload = JSON.parse(storage.getItem(STORAGE_KEY) || '{}')
        if (!plain(payload) || payload.version !== 1 || !plain(payload.overrides)) return {}
        effective(config, payload.overrides)
        return clone(payload.overrides)
      } catch { return {} }
    }
    let overrides = loadOverrides()

    function get() {
      return clone({ version: 1, config: effective(config, overrides), overrides, paletteSettings: paletteStore.load() })
    }

    function validatePalettes(value) {
      assertSafe(value, 'paletteSettings')
      if (Object.keys(value).some(key => !['space', 'planet'].includes(key))) throw new Error('unknown paletteSettings key')
      if (!['auto', ...Object.keys(config.palettes)].includes(value.space)) throw new Error(`unknown space palette ${value.space}`)
      if (!['auto', ...Object.keys(config.palettes)].includes(value.planet)) throw new Error(`unknown planet palette ${value.planet}`)
      return { space: value.space, planet: value.planet }
    }

    function commit(nextOverrides, nextPalettes) {
      const candidate = clone(nextOverrides)
      const palettes = validatePalettes(nextPalettes)
      effective(config, candidate)
      paletteStore.save(palettes)
      overrides = candidate
      if (storage) {
        try { storage.setItem(STORAGE_KEY, JSON.stringify({ version: 1, overrides })) } catch { /* UI remains usable. */ }
      }
      const state = get()
      onChange(state)
      return state
    }

    function apply(patch) {
      assertSafe(patch, 'patch')
      const { paletteSettings, ...uiPatch } = patch
      const schema = { modes: config.modes, text: config.text, content: config.content, appearance: config.appearance }
      const merged = mergeOverrides(schema, overrides, uiPatch)
      return commit(merged, paletteSettings === undefined ? paletteStore.load() : paletteSettings)
    }

    function reset() { return commit({}, paletteStore.load()) }

    function exportSettings() {
      return JSON.stringify({ version: 1, overrides, paletteSettings: paletteStore.load() })
    }

    function importSettings(json) {
      const payload = typeof json === 'string' ? JSON.parse(json) : clone(json)
      assertSafe(payload, 'import')
      if (payload.version !== 1 || !plain(payload.overrides) || !plain(payload.paletteSettings)) throw new Error('invalid settings payload')
      return commit(payload.overrides, payload.paletteSettings)
    }

    return { get, apply, reset, exportSettings, importSettings }
  }

  return { STORAGE_KEY, createSettings }
})
