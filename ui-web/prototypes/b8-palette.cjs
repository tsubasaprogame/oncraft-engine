(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Palette = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const AUTO = 'auto'
  const STORAGE_KEY = 'oncraft.b8.palette.v1'

  function palette(accent, strong, rgb, bg, panel, raised, ink, muted, line, shade) {
    return Object.freeze({
      '--accent': accent,
      '--accent-strong': strong,
      '--accent-rgb': rgb,
      '--bg': bg,
      '--panel': panel,
      '--panel-raised': raised,
      '--ink': ink,
      '--muted': muted,
      '--line': line,
      '--scene-shade': shade,
      '--danger': '#E87878',
    })
  }

  const PALETTES = Object.freeze({
    human: palette('#5DA9E9', '#8CC7F5', '93 169 233', '#0B1118', '#101923', '#142231', '#EAF2F8', '#8C9CAE', '#D5E8F522', '#07101B'),
    reglane: palette('#E69B63', '#F2BC91', '230 155 99', '#120F0C', '#1B1612', '#251D17', '#F3ECE6', '#A99A8E', '#F1DFCF22', '#120C08'),
    ksi: palette('#82D46E', '#ACE69E', '130 212 110', '#0C110C', '#121A13', '#19241A', '#EDF3EA', '#93A48F', '#DDEDDA22', '#081109'),
    morn: palette('#B7B7F2', '#D5D5FA', '183 183 242', '#100F17', '#181722', '#211F2E', '#F0EFF8', '#A19FB5', '#E4E3F522', '#0D0B17'),
    tikhie: palette('#E8CE62', '#F4DF91', '232 206 98', '#12110B', '#1B1A12', '#252319', '#F3F0E4', '#AAA58D', '#EEE7CC22', '#121006'),
    kovanye: palette('#E46F61', '#F0988D', '228 111 97', '#130D0C', '#1D1412', '#281B18', '#F4EAE7', '#AC9892', '#F0DAD522', '#150A08'),
    'classic-green': palette('#B7F36B', '#D3FA9D', '183 243 107', '#0D100C', '#10170F', '#142014', '#EDF2E9', '#8D988A', '#EDF2E922', '#071008'),
  })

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
