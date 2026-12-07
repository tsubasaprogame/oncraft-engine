const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

const root = path.resolve(__dirname, '../assets/procedural/references/base-poses/v1')
const variants = [
  ['human', 'actor-a'], ['human', 'actor-b'],
  ['ksi', 'actor-a'], ['ksi', 'actor-b'],
  ['reglane', 'actor-a'], ['reglane', 'actor-b'],
  ['morn', 'actor-a'],
  ['tikhie', 'actor-a'], ['tikhie', 'actor-b'],
  ['kovanye', 'actor-a'], ['kovanye', 'actor-b'],
]
const views = ['front', 'right', 'left', 'back']
const relativePath = (race, variant, view) => `${race}/${variant}${view === 'front' ? '' : `-${view}`}.png`

test('base pose library has four transparent full-size views for eleven accepted characters', () => {
  for (const [race, variant] of variants) {
    for (const view of views) {
      const file = path.join(root, relativePath(race, variant, view))
      assert.equal(fs.existsSync(file), true, `${race}/${variant}/${view} is missing`)
      const png = fs.readFileSync(file)
      assert.equal(png.toString('hex', 0, 8), '89504e470d0a1a0a', `${file} is not PNG`)
      assert.equal(png.readUInt32BE(16), 1024, `${file} width`)
      assert.equal(png.readUInt32BE(20), 1536, `${file} height`)
      assert.equal(png[25], 6, `${file} must have an alpha channel`)
    }
  }
  assert.equal(fs.existsSync(path.join(root, 'morn/actor-b.png')), false, 'rejected Morn actor-b must be removed')
})

test('manifest describes every accepted view exactly once and remains production-only', () => {
  const manifest = JSON.parse(fs.readFileSync(path.join(root, 'manifest.json'), 'utf8'))
  assert.equal(manifest.runtime, false)
  assert.equal(manifest.references.length, variants.length * views.length)
  const actual = new Set(manifest.references.map((entry) => `${entry.race}/${entry.variant}/${entry.view}`))
  assert.equal(actual.size, manifest.references.length)
  for (const [race, variant] of variants) {
    for (const view of views) {
      const key = `${race}/${variant}/${view}`
      assert.equal(actual.has(key), true, `${key} missing from manifest`)
      const entry = manifest.references.find((item) => item.race === race && item.variant === variant && item.view === view)
      assert.equal(entry.path, relativePath(race, variant, view))
      assert.equal(entry.width, 1024)
      assert.equal(entry.height, 1536)
    }
  }
})
