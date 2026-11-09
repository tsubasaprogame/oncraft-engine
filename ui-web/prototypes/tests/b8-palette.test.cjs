const test = require('node:test')
const assert = require('node:assert/strict')
const {
  DEFAULT_SETTINGS,
  normalizeSettings,
  resolvePaletteId,
  applyPalette,
  createPaletteStore,
} = require('../b8-palette.cjs')

test('defaults keep space and planet automatic and independent', () => {
  assert.deepEqual(DEFAULT_SETTINGS, { space: 'auto', planet: 'auto' })
  assert.equal(resolvePaletteId({ context: 'space', settings: DEFAULT_SETTINGS, playerRaceId: 'morn' }), 'morn')
  assert.equal(resolvePaletteId({ context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'human' }), 'human')
})

test('fixed space and planet palettes do not affect each other', () => {
  const settings = { space: 'ksi', planet: 'classic-green' }
  assert.equal(resolvePaletteId({ context: 'space', settings, playerRaceId: 'human' }), 'ksi')
  assert.equal(resolvePaletteId({ context: 'city', settings, planetRaceId: 'human' }), 'classic-green')
})

test('invalid races and settings fall back safely', () => {
  assert.deepEqual(normalizeSettings({ space: 'broken', planet: 42 }), DEFAULT_SETTINGS)
  assert.equal(resolvePaletteId({ context: 'space', settings: DEFAULT_SETTINGS, playerRaceId: 'unknown' }), 'human')
  assert.equal(resolvePaletteId({ context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'unknown' }), 'human')
})

test('store survives malformed JSON and denied storage', () => {
  const malformed = createPaletteStore({ getItem: () => '{bad', setItem: () => {} })
  assert.deepEqual(malformed.load(), DEFAULT_SETTINGS)
  const denied = createPaletteStore({
    getItem: () => { throw new Error('denied') },
    setItem: () => { throw new Error('denied') },
  })
  assert.deepEqual(denied.load(), DEFAULT_SETTINGS)
  assert.deepEqual(denied.save({ space: 'ksi', planet: 'auto' }), { space: 'ksi', planet: 'auto' })
})

test('store normalizes persisted values', () => {
  let value = JSON.stringify({ space: 'tikhie', planet: 'kovanye' })
  const store = createPaletteStore({ getItem: () => value, setItem: (_, next) => { value = next } })
  assert.deepEqual(store.load(), { space: 'tikhie', planet: 'kovanye' })
  store.save({ space: 'invalid', planet: 'reglane' })
  assert.deepEqual(store.load(), { space: 'auto', planet: 'reglane' })
})

test('applyPalette sets data attribute and semantic tokens', () => {
  const values = {}
  const root = { dataset: {}, style: { setProperty: (key, value) => { values[key] = value } } }
  const id = applyPalette(root, { context: 'city', settings: DEFAULT_SETTINGS, planetRaceId: 'human' })
  assert.equal(id, 'human')
  assert.equal(root.dataset.palette, 'human')
  assert.equal(values['--accent'], '#5DA9E9')
  assert.equal(values['--accent-rgb'], '93 169 233')
  assert.equal(values['--danger'], '#E87878')
})


const { PALETTES } = require('../b8-palette.cjs')

test('every effective palette exposes semantic space tokens', () => {
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--space-bg'], 'var(--bg)', id)
    assert.match(palette['--space-haze-primary'], /var\(--accent\)/, id)
    assert.match(palette['--space-metal-light'], /var\(--ink\)/, id)
  }
})

test('applyPalette installs space tokens on the root element', () => {
  const values = {}
  const root = { dataset: {}, style: { setProperty: (key, value) => { values[key] = value } } }
  applyPalette(root, { context: 'space', settings: { space: 'morn', planet: 'auto' }, playerRaceId: 'human' })
  assert.equal(root.dataset.palette, 'morn')
  assert.equal(values['--accent'], '#B7B7F2')
  assert.equal(values['--space-bg'], 'var(--bg)')
  assert.match(values['--space-ship-hull'], /var\(--panel-raised\)/)
})

test('every effective palette inherits scene depth tokens', () => {
  const config = require('../b8-ui-config.cjs')
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--scene-ship-highlight'], config.sceneTokens['--scene-ship-highlight'], id)
    assert.equal(palette['--scene-social-vignette'], config.sceneTokens['--scene-social-vignette'], id)
  }
})
