const test = require('node:test')
const assert = require('node:assert/strict')
const { STORAGE_KEY, defaultLayout, normalizeLayout, reduceLayout, createStore } = require('../b8-hud-layout.cjs')

const ids = ['news', 'search', 'ship', 'inventory']
function memoryStorage() {
  const values = new Map()
  return { getItem: key => values.get(key) || null, setItem: (key, value) => values.set(key, value), value: key => values.get(key) }
}

test('default and malformed storage contain every known icon exactly once', () => {
  assert.deepEqual(defaultLayout(ids), { version: 1, docked: ids, free: {} })
  const normalized = normalizeLayout({ version: 1, docked: ['ship', 'ship', 'unknown'], free: { news: { x: 2, y: -1 }, ship: { x: 0.2, y: 0.2 }, bad: { x: 0, y: 0 }, inventory: { x: 'bad', y: 0 } } }, ids)
  assert.deepEqual(normalized, { version: 1, docked: ['ship', 'search', 'inventory'], free: { news: { x: 1, y: 0 } } })
  assert.deepEqual(normalizeLayout('{bad', ids), defaultLayout(ids))
})

test('dock reorders without duplicates and free returns to the dock', () => {
  const initial = defaultLayout(ids)
  const moved = reduceLayout(initial, ids, { type: 'dock', id: 'news', index: 3 })
  assert.deepEqual(moved.docked, ['search', 'ship', 'inventory', 'news'])
  const freed = reduceLayout(moved, ids, { type: 'free', id: 'ship', x: 0.4, y: 0.3 })
  assert.deepEqual(freed.docked, ['search', 'inventory', 'news'])
  assert.deepEqual(freed.free.ship, { x: 0.4, y: 0.3 })
  const docked = reduceLayout(freed, ids, { type: 'dock', id: 'ship', index: 0 })
  assert.deepEqual(docked.docked, ['ship', 'search', 'inventory', 'news'])
  assert.deepEqual(docked.free, {})
})

test('reset inserts before the next default sibling without resetting custom order', () => {
  const custom = { version: 1, docked: ['inventory', 'news'], free: { ship: { x: 0.5, y: 0.5 }, search: { x: 0.2, y: 0.2 } } }
  const reset = reduceLayout(custom, ids, { type: 'reset', id: 'ship' })
  assert.deepEqual(reset.docked, ['ship', 'inventory', 'news'])
  assert.deepEqual(reset.free, { search: { x: 0.2, y: 0.2 } })
  const last = reduceLayout(reset, ids, { type: 'reset', id: 'inventory' })
  assert.deepEqual(last.docked, ['ship', 'news', 'inventory'])
})

test('store persists snapshots and denied storage remains usable', () => {
  const storage = memoryStorage()
  const store = createStore({ ids, storage })
  store.update({ type: 'free', id: 'news', x: 0.25, y: 0.75 })
  assert.deepEqual(createStore({ ids, storage }).get().free.news, { x: 0.25, y: 0.75 })
  assert.equal(JSON.parse(storage.value(STORAGE_KEY)).version, 1)
  const denied = createStore({ ids, storage: { getItem() { throw new Error('denied') }, setItem() { throw new Error('denied') } } })
  assert.doesNotThrow(() => denied.update({ type: 'dock', id: 'news', index: 2 }))
  assert.deepEqual(denied.get().docked, ['search', 'ship', 'news', 'inventory'])
})
