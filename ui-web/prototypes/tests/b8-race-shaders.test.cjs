const test = require('node:test')
const assert = require('node:assert/strict')
const { VERTEX_SOURCE, FRAGMENT_SOURCE } = require('../b8-race-shaders.cjs')

test('shader catalog keeps scalar races and exposes a multichannel Kovanye path', () => {
  assert.match(VERTEX_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /out vec4 outColor/)
  for (const name of ['humanMaterial', 'reglaneMaterial', 'ksiMaterial', 'mornMaterial', 'tikhieMaterial', 'classicMaterial']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`float ${name}\\(`))
  }
  assert.match(FRAGMENT_SOURCE, /vec4 kovanyeMaterial\(/)
  assert.match(FRAGMENT_SOURCE, /vec4 kovanyeConnector\(/)
  for (const uniform of [
    'uRect', 'uResolution', 'uDpr', 'uTime', 'uAccent', 'uPhase', 'uIntensity',
    'uState', 'uEventAge', 'uKind', 'uEffect', 'uConnector', 'uSteel', 'uBrass', 'uPointer',
  ]) assert.match(FRAGMENT_SOURCE, new RegExp(`uniform .*${uniform}`))
})
