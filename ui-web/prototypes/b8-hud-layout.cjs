(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8HudLayout = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const STORAGE_KEY = 'b8:hud-layout:v1'
  const clamp01 = value => Math.max(0, Math.min(1, Number.isFinite(Number(value)) ? Number(value) : 0))
  const defaultLayout = ids => ({ version: 1, docked: [...ids], free: {} })

  function normalizeLayout(value, ids) {
    const known = new Set(ids), docked = [], free = {}
    if (value && value.version === 1 && Array.isArray(value.docked)) {
      for (const id of value.docked) if (known.has(id) && !docked.includes(id)) docked.push(id)
    }
    if (value && value.version === 1 && value.free && typeof value.free === 'object' && !Array.isArray(value.free)) {
      for (const [id, point] of Object.entries(value.free)) {
        if (!known.has(id) || docked.includes(id) || !point || !Number.isFinite(Number(point.x)) || !Number.isFinite(Number(point.y))) continue
        free[id] = { x: clamp01(point.x), y: clamp01(point.y) }
      }
    }
    for (const id of ids) if (!docked.includes(id) && !free[id]) docked.push(id)
    return { version: 1, docked, free }
  }

  function reduceLayout(layout, ids, change) {
    const current = normalizeLayout(layout, ids)
    if (!ids.includes(change.id) || !['dock', 'free', 'reset'].includes(change.type)) return current
    const docked = current.docked.filter(id => id !== change.id), free = { ...current.free }
    delete free[change.id]
    if (change.type === 'free') free[change.id] = { x: clamp01(change.x), y: clamp01(change.y) }
    else {
      let index = docked.length
      if (change.type === 'dock') index = Math.max(0, Math.min(docked.length, Math.trunc(Number(change.index) || 0)))
      else {
        const next = ids.slice(ids.indexOf(change.id) + 1).find(id => docked.includes(id))
        if (next) index = docked.indexOf(next)
      }
      docked.splice(index, 0, change.id)
    }
    return normalizeLayout({ version: 1, docked, free }, ids)
  }

  function createStore({ ids, storage }) {
    let current
    try { current = normalizeLayout(JSON.parse(storage?.getItem(STORAGE_KEY) || 'null'), ids) }
    catch { current = defaultLayout(ids) }
    const snapshot = () => ({ version: 1, docked: [...current.docked], free: Object.fromEntries(Object.entries(current.free).map(([id, point]) => [id, { ...point }])) })
    return {
      get: snapshot,
      update(change) {
        current = reduceLayout(current, ids, change)
        try { storage?.setItem(STORAGE_KEY, JSON.stringify(current)) } catch { /* HUD remains usable. */ }
        return snapshot()
      },
    }
  }
  return { STORAGE_KEY, defaultLayout, normalizeLayout, reduceLayout, createStore }
})
