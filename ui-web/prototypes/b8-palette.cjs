(function (root, factory) {
  const dependency = typeof module === 'object' && module.exports
    ? require('./b8-ui-config.cjs')
    : root.B8UIConfig
  const api = factory(dependency)
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Palette = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function (config) {
  const AUTO = 'auto'
  const STORAGE_KEY = 'oncraft.b8.palette.v1'
  const PALETTES = Object.freeze(Object.fromEntries(
    Object.entries(config.palettes).map(([id, palette]) => [
      id,
      Object.freeze({
        ...palette.tokens,
        ...config.spaceTokens,
        ...config.sceneTokens,
        ...config.hudTokens,
        ...config.hudMaterials[id],
      }),
    ]),
  ))

  const DEFAULT_SETTINGS = Object.freeze({ space: AUTO, planet: AUTO })

  function normalizeChoice(value) {
    return value === AUTO || Object.hasOwn(PALETTES, value) ? value : AUTO
  }

  function normalizeSettings(value) {
    return {
      space: normalizeChoice(value && value.space),
      planet: normalizeChoice(value && value.planet),
    }
  }

  function resolvePaletteId(input) {
    const context = input.context === 'space' ? 'space' : 'city'
    const settings = normalizeSettings(input.settings)
    const settingKey = context === 'space' ? 'space' : 'planet'
    if (settings[settingKey] !== AUTO) return settings[settingKey]
    const raceId = context === 'space' ? input.playerRaceId : input.planetRaceId
    return Object.hasOwn(PALETTES, raceId) ? raceId : 'human'
  }

  function applyPalette(rootElement, input) {
    const id = resolvePaletteId(input)
    rootElement.dataset.palette = id
    for (const [name, value] of Object.entries(PALETTES[id])) rootElement.style.setProperty(name, value)
    return id
  }

  function defaultStorage() {
    try { return globalThis.localStorage || null } catch { return null }
  }

  function createPaletteStore(storage) {
    const target = arguments.length ? storage : defaultStorage()
    return {
      load() {
        if (!target) return { ...DEFAULT_SETTINGS }
        try { return normalizeSettings(JSON.parse(target.getItem(STORAGE_KEY) || '{}')) }
        catch { return { ...DEFAULT_SETTINGS } }
      },
      save(value) {
        const normalized = normalizeSettings(value)
        if (target) {
          try { target.setItem(STORAGE_KEY, JSON.stringify(normalized)) } catch { /* UI remains usable without persistence. */ }
        }
        return normalized
      },
    }
  }

  return { PALETTES, DEFAULT_SETTINGS, STORAGE_KEY, normalizeSettings, resolvePaletteId, applyPalette, createPaletteStore }
})
