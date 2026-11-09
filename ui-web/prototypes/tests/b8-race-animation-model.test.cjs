const test = require('node:test')
const assert = require('node:assert/strict')
const model = require('../b8-race-animation-model.cjs')

test('all motion presets map to effects and off is disabled', () => {
  assert.deepEqual(Object.values(model.EFFECT_IDS), [0, 1, 2, 3, 4, 5, 6])
  assert.equal(model.effectForMotion('ksi'), 2)
  assert.equal(model.effectForMotion('off'), -1)
  assert.equal(model.effectForMotion('unknown'), -1)
  assert.equal(model.shouldAnimate({ enabled: true, reducedMotion: false, motion: 'ksi' }), true)
  for (const input of [
    { enabled: false, reducedMotion: false, motion: 'ksi' },
    { enabled: true, reducedMotion: true, motion: 'ksi' },
    { enabled: true, reducedMotion: false, motion: 'off' },
  ]) assert.equal(model.shouldAnimate(input), false)
})

test('stable phase is bounded reproducible and id dependent', () => {
  for (const id of ['dock', 'popover:journal', 'icon:inventory', 'connector:bar']) {
    const value = model.stablePhase(id)
    assert.ok(value >= 0 && value < 1)
    assert.equal(model.stablePhase(id), value)
  }
  assert.notEqual(model.stablePhase('bar'), model.stablePhase('archive'))
})
