const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')

test('catalog contains every palette, semantic space tokens and metadata', () => {
  assert.equal(config.version, 1)
  assert.deepEqual(Object.keys(config.palettes), [
    'human', 'reglane', 'ksi', 'morn', 'tikhie', 'kovanye', 'classic-green',
  ])
  for (const [id, palette] of Object.entries(config.palettes)) {
    assert.ok(palette.label.length > 0, id)
    assert.equal(typeof palette.tokens['--accent'], 'string', id)
    assert.equal(typeof palette.tokens['--panel'], 'string', id)
  }
  for (const token of [
    '--space-bg', '--space-haze-primary', '--space-haze-secondary',
    '--space-metal-light', '--space-metal-mid', '--space-metal-dark',
    '--space-ship-hull', '--space-ship-shadow', '--space-ship-glass',
  ]) assert.equal(typeof config.spaceTokens[token], 'string', token)
  assert.match(config.paletteAuto.swatch, /linear-gradient/)
})

test('modes, text and space object ids are complete and unique', () => {
  assert.deepEqual(Object.keys(config.modes), ['space', 'city', 'bar', 'government'])
  assert.equal(config.modes.bar.socialDialogueHeight, undefined)
  assert.equal(config.defaults.socialDialogueHeight, 190)
  const objects = config.content.spaceObjects
  assert.deepEqual(objects.map(object => object.id), ['earth', 'meridian', 'warden'])
  assert.equal(new Set(objects.map(object => object.id)).size, objects.length)
  for (const object of objects) {
    assert.ok(['planet', 'trader', 'patrol'].includes(object.type))
    assert.equal(object.action, 'select-space-target')
    assert.ok(Number.isFinite(object.position.x))
    assert.ok(Number.isFinite(object.position.y))
    const [group, key] = object.labelKey.split('.')
    assert.equal(typeof config.text[group][key], 'string')
    const [kindGroup, kindKey] = object.kindKey.split('.')
    assert.equal(typeof config.text[kindGroup][kindKey], 'string')
  }
})


test('material and motion tokens are shared by every palette', () => {
  assert.deepEqual(config.motion, { pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 })
  for (const token of [
    '--hud-edge-dark', '--hud-edge-mid', '--hud-edge-light',
    '--hud-surface', '--hud-inset', '--hud-shadow',
  ]) assert.equal(typeof config.hudTokens[token], 'string', token)
  const { PALETTES } = require('../b8-palette.cjs')
  for (const [id, palette] of Object.entries(PALETTES)) {
    assert.equal(palette['--hud-edge-mid'], config.hudTokens['--hud-edge-mid'], id)
    assert.equal(palette['--hud-surface'], config.hudTokens['--hud-surface'], id)
  }
})


test('each race has a distinct central HUD material without changing shared geometry', () => {
  const { PALETTES } = require('../b8-palette.cjs')
  const signatures = new Set()
  for (const id of Object.keys(config.palettes)) {
    const material = config.hudMaterials[id]
    assert.ok(material, id)
    for (const token of ['--hud-texture', '--hud-rim', '--hud-corner-radius']) {
      assert.equal(typeof material[token], 'string', `${id}:${token}`)
      assert.equal(PALETTES[id][token], material[token], `${id}:${token}`)
    }
    signatures.add(`${material['--hud-texture']}|${material['--hud-rim']}`)
  }
  assert.equal(signatures.size, Object.keys(config.palettes).length)
})

test('appearance presets are complete distinct and independently selectable', () => {
  assert.deepEqual(config.appearance, { frame: 'auto', motion: 'auto', reducedMotion: false, raceAnimation: false })
  const requiredFrame = ['--hud-bevel', '--hud-ornament', '--hud-inner-rim']
  const requiredMotion = [
    '--b8-motion-press', '--b8-motion-hover', '--b8-motion-panel', '--b8-motion-stagger',
    '--hud-motion-ease', '--hud-enter-x', '--hud-enter-y', '--hud-enter-scale',
    '--hud-exit-x', '--hud-exit-y', '--hud-exit-scale', '--hud-control-y', '--hud-context-scale',
  ]
  const signatures = new Set()
  for (const id of Object.keys(config.palettes)) {
    for (const token of requiredFrame) assert.equal(typeof config.hudMaterials[id][token], 'string', `${id}:${token}`)
    assert.equal(typeof config.motionPresets[id].label, 'string')
    for (const token of requiredMotion) assert.equal(typeof config.motionPresets[id].tokens[token], 'string', `${id}:${token}`)
    signatures.add(JSON.stringify(config.motionPresets[id].tokens))
  }
  assert.equal(signatures.size, Object.keys(config.palettes).length)
  for (const token of requiredMotion) assert.equal(typeof config.motionPresets.off.tokens[token], 'string', `off:${token}`)
})

test('scene depth tokens are complete and palette driven', () => {
  for (const token of [
    '--scene-city-haze', '--scene-city-vignette', '--scene-social-vignette',
    '--scene-social-actor-filter', '--scene-social-layer-filter',
    '--scene-star-dim', '--scene-star-bright', '--scene-planet-ocean-light',
    '--scene-planet-ocean-mid', '--scene-planet-ocean-dark', '--scene-planet-land',
    '--scene-planet-atmosphere', '--scene-planet-cloud', '--scene-planet-night',
    '--scene-planet-city-light', '--scene-ship-highlight', '--scene-ship-seam',
    '--scene-ship-engine', '--scene-ship-shadow',
  ]) assert.equal(typeof config.sceneTokens[token], 'string', token)
  assert.match(config.sceneTokens['--scene-ship-highlight'], /var\(--ink\)/)
  assert.match(config.sceneTokens['--scene-ship-engine'], /var\(--accent-strong\)/)
})


test('kovanye exposes distinct steel brass and recessed static material roles', () => {
  const material = config.hudMaterials.kovanye
  for (const token of ['--hud-steel-rgb', '--hud-brass-rgb', '--hud-recess-rgb']) {
    assert.equal(typeof config.hudTokens[token], 'string', token)
    assert.match(material[token], /^\d+ \d+ \d+$/, token)
  }
  assert.match(material['--hud-rim'], /hud-brass-rgb/)
  assert.match(material['--hud-inner-rim'], /hud-brass-rgb/)
  assert.match(material['--hud-bevel'], /hud-steel-rgb/)
  assert.notEqual(material['--hud-texture'], config.hudMaterials.human['--hud-texture'])
})
