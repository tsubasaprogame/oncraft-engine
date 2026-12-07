const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { createPaletteStore } = require('../b8-palette.cjs')
const { createSettings, STORAGE_KEY } = require('../b8-ui-settings.cjs')

function memoryStorage() {
  const values = new Map()
  return {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value),
    value: key => values.get(key),
  }
}

function fixture(storage = memoryStorage()) {
  let palettes = { space: 'auto', planet: 'auto' }
  const paletteStore = createPaletteStore({
    getItem: () => JSON.stringify(palettes),
    setItem: (_, value) => { palettes = JSON.parse(value) },
  })
  let changes = 0
  const settings = createSettings({ config, paletteStore, storage, onChange: () => { changes += 1 } })
  return { settings, storage, paletteStore, changes: () => changes }
}

test('mode inherits defaults and partial apply preserves sibling settings', () => {
  const { settings } = fixture()
  settings.apply({ modes: { space: { enterDurationMs: 420 } }, text: { space: { courseHint: 'Новая подсказка' } } })
  const state = settings.get()
  assert.equal(state.config.modes.space.enterDurationMs, 420)
  assert.equal(state.config.modes.bar.socialDialogueHeight, 190)
  assert.equal(state.config.modes.government.socialDialogueHeight, 190)
  assert.equal(state.config.text.space.bearing, 'КУРС 042 · СЕКТОР 07')
  assert.equal(state.config.text.space.courseHint, 'Новая подсказка')
})

test('content arrays replace rather than merge', () => {
  const { settings } = fixture()
  const first = config.content.spaceObjects[0]
  settings.apply({ content: { spaceObjects: [first] } })
  assert.deepEqual(settings.get().config.content.spaceObjects, [first])
})

test('invalid nested values and prototype keys are rejected atomically', () => {
  const { settings } = fixture()
  settings.apply({ text: { space: { courseHint: 'До ошибки' } } })
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ modes: { unknown: { dockGap: 4 } } }), /unknown/)
  assert.throws(() => settings.apply({ text: { space: { courseHint: 42 } } }), /string/)
  assert.throws(() => settings.importSettings('{"version":1,"overrides":{"modes":{"space":{"enterDurationMs":500}},"__proto__":{"polluted":true}},"paletteSettings":{"space":"auto","planet":"auto"}}'))
  assert.equal(settings.exportSettings(), before)
  assert.equal({}.polluted, undefined)
})

test('export and import restore overrides and both palette choices', () => {
  const source = fixture()
  source.settings.apply({ paletteSettings: { space: 'morn', planet: 'ksi' }, text: { space: { bearing: 'ТЕСТ' } } })
  const json = source.settings.exportSettings()
  const target = fixture()
  target.settings.importSettings(json)
  assert.equal(target.settings.get().config.text.space.bearing, 'ТЕСТ')
  assert.deepEqual(target.settings.get().paletteSettings, { space: 'morn', planet: 'ksi' })
  assert.equal(JSON.parse(target.storage.value(STORAGE_KEY)).version, 1)
  target.settings.reset()
  assert.equal(target.settings.get().config.text.space.bearing, 'КУРС 042 · СЕКТОР 07')
  assert.deepEqual(target.settings.get().paletteSettings, { space: 'morn', planet: 'ksi' })
})

test('malformed and denied storage falls back without breaking settings', () => {
  const malformed = fixture({ getItem: () => '{bad', setItem: () => {} })
  assert.equal(malformed.settings.get().config.modes.space.enterDurationMs, 240)
  const denied = fixture({ getItem: () => { throw new Error('denied') }, setItem: () => { throw new Error('denied') } })
  assert.doesNotThrow(() => denied.settings.apply({ modes: { city: { dockGap: 8 } } }))
  assert.equal(denied.settings.get().config.modes.city.dockGap, 8)
})

test('appearance survives round trip and invalid presets are atomic', () => {
  const { settings } = fixture()
  settings.apply({ appearance: { frame: 'ksi', motion: 'kovanye', reducedMotion: true, raceAnimation: false } })
  assert.deepEqual(settings.get().config.appearance, { frame: 'ksi', motion: 'kovanye', reducedMotion: true, raceAnimation: false })
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ appearance: { frame: 'unknown' } }), /appearance.frame/)
  assert.throws(() => settings.apply({ appearance: { motion: 'unknown' } }), /appearance.motion/)
  assert.equal(settings.exportSettings(), before)
  const target = fixture()
  target.settings.importSettings(before)
  assert.deepEqual(target.settings.get().config.appearance, { frame: 'ksi', motion: 'kovanye', reducedMotion: true, raceAnimation: false })
})


test('race animation persists and invalid type is atomic', () => {
  const { settings } = fixture()
  settings.apply({ appearance: { raceAnimation: true } })
  assert.equal(settings.get().config.appearance.raceAnimation, true)
  const before = settings.exportSettings()
  assert.throws(() => settings.apply({ appearance: { raceAnimation: 'yes' } }), /appearance.raceAnimation must be boolean/)
  assert.equal(settings.exportSettings(), before)
  const target = fixture()
  target.settings.importSettings(before)
  assert.equal(target.settings.get().config.appearance.raceAnimation, true)
})
