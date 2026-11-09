const test = require('node:test')
const assert = require('node:assert/strict')
const config = require('../b8-ui-config.cjs')
const { renderObject } = require('../b8-space-renderer.cjs')

test('renderer preserves stable ids, positions and semantic materials', () => {
  const object = config.content.spaceObjects[1]
  const svg = renderObject(object, config.text)
  assert.match(svg, /data-space-target="meridian"/)
  assert.match(svg, /transform="translate\(360 235\)"/)
  assert.match(svg, /id="target-weapons-meridian"/)
  assert.match(svg, /var\(--space-ship-hull\)/)
  assert.doesNotMatch(svg, /#344a3e|#3e5145|#1c2e26/)
})

test('renderer escapes configurable text', () => {
  const object = { ...config.content.spaceObjects[2], id: 'safe-id' }
  const text = { space: { warden: '<img src=x onerror=alert(1)>', wardenKind: 'A & B' } }
  const svg = renderObject(object, text)
  assert.match(svg, /&lt;IMG SRC=X ONERROR=ALERT\(1\)&gt;/)
  assert.match(svg, /A &amp; B/)
  assert.doesNotMatch(svg, /<IMG/)
})

test('NPC ships add decorative depth without replacing semantic hulls or hit areas', () => {
  for (const object of config.content.spaceObjects.filter(item => item.type !== 'planet')) {
    const svg = renderObject(object, config.text)
    assert.match(svg, /class="space-ship-detail"/)
    assert.match(svg, /var\(--scene-ship-seam\)/)
    assert.match(svg, /var\(--space-ship-hull\)/)
    assert.match(svg, /fill="transparent"/)
    assert.match(svg, new RegExp(`transform="translate\\(${object.position.x} ${object.position.y}\\)"`))
  }
})
