(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8RaceAnimationModel = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const EFFECT_IDS = Object.freeze({ human: 0, reglane: 1, ksi: 2, morn: 3, tikhie: 4, kovanye: 5, 'classic-green': 6 })
  const KIND_IDS = Object.freeze({ frame: 0, icon: 1, number: 2, label: 3, connector: 4 })

  function effectForMotion(motion) {
    return Object.hasOwn(EFFECT_IDS, motion) ? EFFECT_IDS[motion] : -1
  }

  function shouldAnimate({ enabled, reducedMotion, motion }) {
    return Boolean(enabled && !reducedMotion && effectForMotion(motion) >= 0)
  }

  function stablePhase(id) {
    let hash = 2166136261
    for (let index = 0; index < id.length; index += 1) {
      hash ^= id.charCodeAt(index)
      hash = Math.imul(hash, 16777619)
    }
    return (hash >>> 0) / 4294967296
  }

  function interactionLevel(current, target, elapsed) {
    const age = Math.max(0, Number.isFinite(elapsed) ? elapsed : 0)
    const rate = target ? 8 : 5
    return target + (current - target) * Math.exp(-rate * age)
  }

  return { EFFECT_IDS, KIND_IDS, effectForMotion, shouldAnimate, stablePhase, interactionLevel }
})
