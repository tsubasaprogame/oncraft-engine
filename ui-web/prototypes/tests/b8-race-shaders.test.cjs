const test = require('node:test')
const assert = require('node:assert/strict')
const { VERTEX_SOURCE, FRAGMENT_SOURCE } = require('../b8-race-shaders.cjs')

test('shader catalog has WebGL2 entry points and every race material', () => {
  assert.match(VERTEX_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /#version 300 es/)
  assert.match(FRAGMENT_SOURCE, /out vec4 outColor/)
  for (const name of ['humanMaterial', 'reglaneMaterial', 'ksiMaterial', 'mornMaterial', 'tikhieMaterial', 'kovanyeMaterial', 'classicMaterial']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`float ${name}\\(`))
  }
  for (const uniform of ['uRect', 'uResolution', 'uDpr', 'uTime', 'uAccent', 'uPhase', 'uIntensity', 'uState', 'uEventAge', 'uKind', 'uEffect', 'uConnector']) {
    assert.match(FRAGMENT_SOURCE, new RegExp(`uniform .*${uniform}`))
  }
})
