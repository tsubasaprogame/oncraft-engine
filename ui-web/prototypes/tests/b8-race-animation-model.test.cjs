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

test('Kovanye interaction rises and cools continuously with clamped elapsed time', () => {
  assert.equal(model.interactionLevel(0, 1, 0), 0)
  assert.equal(model.interactionLevel(1, 0, 0), 1)
  assert.ok(model.interactionLevel(0, 1, 0.25) > 0.85)
  assert.ok(model.interactionLevel(1, 0, 0.25) < 0.3)
  assert.equal(model.interactionLevel(0.4, 1, -5), 0.4)
  const reversed = model.interactionLevel(0.8, 0, 0.1)
  assert.ok(reversed > 0 && reversed < 0.8)
})
