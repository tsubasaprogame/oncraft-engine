const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { applyAppearance } = require('../b8-appearance.cjs')

function root() {
  return { dataset: {}, style: { values: {}, setProperty(key, value) { this.values[key] = value } } }
}

test('auto follows the resolved palette while explicit presets stay independent', () => {
  const target = root()
  assert.deepEqual(applyAppearance(target, { config, paletteId: 'morn', systemReducedMotion: false }), { frame: 'morn', motion: 'morn', reducedMotion: false })
  const explicit = { ...config, appearance: { frame: 'ksi', motion: 'kovanye', reducedMotion: false } }
  assert.deepEqual(applyAppearance(target, { config: explicit, paletteId: 'morn', systemReducedMotion: false }), { frame: 'ksi', motion: 'kovanye', reducedMotion: false })
  assert.equal(target.dataset.hudFrame, 'ksi')
  assert.equal(target.dataset.hudMotion, 'kovanye')
  assert.equal(target.style.values['--hud-corner-radius'], config.hudMaterials.ksi['--hud-corner-radius'])
  assert.equal(target.style.values['--b8-motion-panel'], '150ms')
})

test('off user and system reduced motion are explicit and disable timing', () => {
  for (const input of [
    { config: { ...config, appearance: { frame: 'auto', motion: 'off', reducedMotion: false } }, paletteId: 'human', systemReducedMotion: false },
    { config: { ...config, appearance: { frame: 'auto', motion: 'auto', reducedMotion: true } }, paletteId: 'human', systemReducedMotion: false },
    { config, paletteId: 'human', systemReducedMotion: true },
  ]) {
    const target = root()
    const result = applyAppearance(target, input)
    assert.equal(result.reducedMotion, true)
    assert.equal(target.dataset.reducedMotion, 'true')
  }
})

test('unknown resolved presets fall back to human frames and off motion', () => {
  const target = root()
  const explicit = { ...config, appearance: { frame: 'missing', motion: 'missing', reducedMotion: false } }
  assert.deepEqual(applyAppearance(target, { config: explicit, paletteId: 'also-missing', systemReducedMotion: false }), { frame: 'human', motion: 'off', reducedMotion: true })
  assert.equal(target.style.values['--b8-motion-panel'], '0ms')
})
