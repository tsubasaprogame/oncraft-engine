(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8Appearance = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  function applyAppearance(rootElement, input) {
    const { config, paletteId, systemReducedMotion = false } = input
    const choice = config.appearance
    const frame = choice.frame === 'auto' && Object.hasOwn(config.hudMaterials, paletteId) ? paletteId : choice.frame
    const motion = choice.motion === 'auto' && Object.hasOwn(config.motionPresets, paletteId) ? paletteId : choice.motion
    const safeFrame = Object.hasOwn(config.hudMaterials, frame) ? frame : 'human'
    const safeMotion = Object.hasOwn(config.motionPresets, motion) ? motion : 'off'
    const reducedMotion = Boolean(systemReducedMotion || choice.reducedMotion || safeMotion === 'off')
    const raceAnimation = Boolean(choice.raceAnimation && !reducedMotion)
    rootElement.dataset.hudFrame = safeFrame
    rootElement.dataset.hudMotion = safeMotion
    rootElement.dataset.reducedMotion = String(reducedMotion)
    rootElement.dataset.raceAnimation = String(raceAnimation)
    for (const [name, value] of Object.entries(config.hudMaterials[safeFrame])) rootElement.style.setProperty(name, value)
    for (const [name, value] of Object.entries(config.motionPresets[safeMotion].tokens)) rootElement.style.setProperty(name, value)
    return { frame: safeFrame, motion: safeMotion, reducedMotion, raceAnimation }
  }
  return { applyAppearance }
})
