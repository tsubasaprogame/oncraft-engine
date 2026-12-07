(function (root, factory) {
  const api = factory(root.B8RaceAnimationModel, root.B8WebGLRenderer)
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8RaceAnimation = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function (model, rendererApi) {
  const REGION_SELECTORS = [
    ['frame', '.city-bottom, .city-bottom>[data-hud-module], .city-dock, .popover:not(.hidden)'],
    ['icon', '.city-bottom .utility.icon-button, .module-icon, .npc-avatar'],
    ['number', '.resources b, .facts b, .service-stat b, .segment-stat b'],
    ['label', '.eyebrow, .system span, .blueprint-label'],
  ]
  const INTENSITY = { frame: 0.11, icon: 0.12, number: 0.08, label: 0.07, connector: 0.16 }

  function cubicFromPath(path) {
    const values = path.getAttribute('d').match(/-?\d+(?:\.\d+)?/g)?.map(Number) || []
    return values.length === 8 ? values : null
  }

  function create({ root, frame, getConfig }) {
    let canvas = null
    let renderer = null
    let raf = 0
    let destroyed = false
    let dirty = true
    let lastDraw = 0
    let boostUntil = 0
    let frameCount = 0
    let drawCalls = 0
    let effectiveDpr = 1
    let lastError = ''
    let regions = []
    let openPanels = 0
    let connectorCount = 0
    const pulses = new Map()
    const interactions = new Map()
    const pointers = new Map()
    const media = matchMedia('(prefers-reduced-motion: reduce)')

    function accentColor() {
      const channels = getComputedStyle(root).getPropertyValue('--accent-rgb').trim().split(/[ ,]+/).map(Number)
      return channels.length === 3 && channels.every(Number.isFinite) ? channels.map(value => value / 255) : [0.5, 0.8, 0.4]
    }

    function rgbToken(name, fallback) {
      const channels = getComputedStyle(root).getPropertyValue(name).trim().split(/[ ,]+/).map(Number)
      return channels.length === 3 && channels.every(Number.isFinite) ? channels.map(value => value / 255) : fallback
    }

    function interactionAt(id, time) {
      const state = interactions.get(id)
      return state ? model.interactionLevel(state.value, state.target, time - state.since) : 0
    }

    function setInteraction(region, target, event) {
      const time = performance.now() / 1000
      const previous = interactions.get(region.id)
      const current = previous ? interactionAt(region.id, time) : region.hover
      interactions.set(region.id, { value: current, target, since: time })
      if (event) {
        const rect = region.element.getBoundingClientRect()
        const keyboard = event.type.startsWith('focus')
        const x = keyboard ? 0.5 : Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width))
        const y = keyboard ? 0.5 : Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height))
        pointers.set(region.id, [x, y, 1])
      }
    }

    function eventAge(id, time) {
      const started = pulses.get(id)
      return started === undefined ? 99 : Math.max(0, time - started)
    }

    function stableKey(element, selectorIndex, elementIndex) {
      return element.dataset.utility || element.dataset.hudModule || element.dataset.panelId || element.dataset.building || `${selectorIndex}-${elementIndex}`
    }

    function collect() {
      if (!canvas) return
      const time = performance.now() / 1000
      const frameRect = frame.getBoundingClientRect()
      const color = accentColor()
      const effect = model.effectForMotion(root.dataset.hudMotion)
      const steel = rgbToken('--hud-steel-rgb', [47 / 255, 51 / 255, 56 / 255])
      const brass = rgbToken('--hud-brass-rgb', [164 / 255, 119 / 255, 66 / 255])
      const next = []
      openPanels = 0
      connectorCount = 0
      for (let selectorIndex = 0; selectorIndex < REGION_SELECTORS.length; selectorIndex += 1) {
        const [kindName, selector] = REGION_SELECTORS[selectorIndex]
        const elements = frame.querySelectorAll(selector)
        for (let elementIndex = 0; elementIndex < elements.length; elementIndex += 1) {
          const element = elements[elementIndex]
          if (!element.getClientRects().length) continue
          const rect = element.getBoundingClientRect()
          if (rect.width <= 0 || rect.height <= 0) continue
          const id = `${kindName}:${stableKey(element, selectorIndex, elementIndex)}`
          const open = element.classList.contains('popover') || element.classList.contains('active') || element.classList.contains('hud-module-active') ? 1 : 0
          if (element.classList.contains('popover')) openPanels += 1
          next.push({
            id,
            element,
            x: rect.left - frameRect.left,
            y: rect.top - frameRect.top,
            width: rect.width,
            height: rect.height,
            kind: model.KIND_IDS[kindName],
            effect,
            color,
            steel,
            brass,
            pointer: pointers.get(id) || [0.5, 0.5, 0],
            phase: model.stablePhase(id),
            intensity: INTENSITY[kindName],
            hover: effect === model.EFFECT_IDS.kovanye ? interactionAt(id, time) : (element.matches(':hover') ? 1 : 0),
            open,
            eventAge: eventAge(id, time),
          })
        }
      }
      const connectorElement = frame.querySelector('#city-connector.visible[data-active]')
      const connector = connectorElement && cubicFromPath(connectorElement.querySelector('#city-connector-path'))
      if (connector) {
        const connectorRect = connectorElement.getBoundingClientRect()
        const offsetX = connectorRect.left - frameRect.left
        const offsetY = connectorRect.top - frameRect.top
        const points = connector.map((value, index) => value + (index % 2 === 0 ? offsetX : offsetY))
        const xs = points.filter((_, index) => index % 2 === 0)
        const ys = points.filter((_, index) => index % 2 === 1)
        const left = Math.min(...xs) - 28
        const top = Math.min(...ys) - 28
        const right = Math.max(...xs) + 28
        const bottom = Math.max(...ys) + 28
        const id = `connector:${connectorElement.dataset.active}`
        next.push({
          id,
          element: connectorElement,
          x: left,
          y: top,
          width: right - left,
          height: bottom - top,
          kind: model.KIND_IDS.connector,
          effect,
          color,
          phase: model.stablePhase(id),
          intensity: INTENSITY.connector,
          hover: 0,
          open: 1,
          eventAge: eventAge(id, time),
          connector: points,
        })
        connectorCount = 1
      }
      regions = next
      resizeObserver.disconnect()
      resizeObserver.observe(frame)
      for (const region of regions) if (region.element !== connectorElement) resizeObserver.observe(region.element)
      dirty = false
    }

    function resize() {
      if (!renderer || !canvas) return
      const rect = frame.getBoundingClientRect()
      effectiveDpr = renderer.resize(rect.width, rect.height, devicePixelRatio || 1)
    }

    function render(time) {
      if (!renderer || !canvas) return
      if (dirty) collect()
      resize()
      for (const region of regions) {
        if (pulses.has(region.id)) region.eventAge = eventAge(region.id, time)
        if (region.effect === model.EFFECT_IDS.kovanye && region.kind !== model.KIND_IDS.connector) {
          region.hover = interactionAt(region.id, time)
        }
      }
      renderer.render({ time, regions })
      frameCount += 1
      drawCalls = renderer.diagnostics().drawCalls
    }

    function tick(now) {
      raf = 0
      if (!canvas || document.hidden || destroyed) return
      const fps = now < boostUntil ? 60 : 30
      if (!lastDraw || now - lastDraw >= 1000 / fps - 1) {
        render(now / 1000)
        lastDraw = now
      }
      raf = requestAnimationFrame(tick)
    }

    function ensureLoop() {
      if (!raf && canvas && !document.hidden && !destroyed) raf = requestAnimationFrame(tick)
    }

    function stop() {
      if (raf) cancelAnimationFrame(raf)
      raf = 0
      lastDraw = 0
      resizeObserver.disconnect()
      if (renderer) renderer.dispose()
      renderer = null
      if (canvas) canvas.remove()
      canvas = null
      regions = []
      openPanels = 0
      connectorCount = 0
      interactions.clear()
      pointers.clear()
    }

    function start() {
      if (canvas || destroyed) return
      lastError = ''
      try {
        canvas = document.createElement('canvas')
        canvas.className = 'b8-race-animation-canvas'
        canvas.setAttribute('aria-hidden', 'true')
        frame.appendChild(canvas)
        const target = canvas
        target.addEventListener('webglcontextlost', event => {
          event.preventDefault()
          if (canvas !== target || destroyed) return
          lastError = 'B8 WebGL context lost'
          stop()
        })
        target.addEventListener('webglcontextrestored', () => {
          if (destroyed || (canvas && canvas !== target)) return
          sync()
        })
        renderer = rendererApi.create({ canvas, onError: error => { lastError = String(error) } })
        dirty = true
        collect()
        resize()
        ensureLoop()
      } catch (error) {
        lastError = String(error)
        stop()
      }
    }

    function sync() {
      if (destroyed) return
      const allowed = model.shouldAnimate({
        enabled: root.dataset.raceAnimation === 'true',
        reducedMotion: root.dataset.reducedMotion === 'true' || media.matches,
        motion: root.dataset.hudMotion,
      })
      if (!allowed) {
        stop()
        return
      }
      start()
      dirty = true
      ensureLoop()
    }

    function invalidate() {
      dirty = true
      ensureLoop()
    }

    function pulse(id, started = performance.now() / 1000) {
      pulses.set(id, started)
      boostUntil = performance.now() + 800
      for (const region of regions) if (region.id === id) region.eventAge = 0
      ensureLoop()
    }

    function openPanel(id, started = performance.now() / 1000) {
      if (root.dataset.hudMotion !== 'kovanye') return
      pulse(`frame:${id}`, started)
    }

    function heatConnector(id, started = performance.now() / 1000) {
      if (root.dataset.hudMotion !== 'kovanye') return
      pulse(`connector:${id}`, started)
    }

    function findRegion(target) {
      let found = null
      for (const region of regions) {
        if (!region.element || !region.element.contains(target)) continue
        if (!found || region.width * region.height < found.width * found.height) found = region
      }
      return found
    }

    function hover(event, value) {
      const region = findRegion(event.target)
      if (!region) return
      if (region.effect === model.EFFECT_IDS.kovanye) setInteraction(region, value, event)
      else region.hover = value
    }

    function move(event) {
      const region = findRegion(event.target)
      if (!region || region.effect !== model.EFFECT_IDS.kovanye || region.hover <= 0) return
      const rect = region.element.getBoundingClientRect()
      pointers.set(region.id, [
        Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width)),
        Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height)),
        1,
      ])
    }

    function press(event) {
      if (event.button !== 0) return
      const region = findRegion(event.target)
      if (region && region.effect === model.EFFECT_IDS.kovanye) {
        setInteraction(region, 1, event)
        pulse(region.id)
      }
    }

    function click(event) {
      const region = findRegion(event.target)
      if (region && (region.effect !== model.EFFECT_IDS.kovanye || event.detail === 0)) pulse(region.id)
    }

    function renderAt(seconds) {
      render(seconds)
    }

    function debug() {
      return {
        active: Boolean(canvas && renderer),
        rafActive: Boolean(raf),
        regionCount: regions.length,
        openPanels,
        connectorCount,
        dpr: effectiveDpr,
        drawCalls,
        frameCount,
        pulseCount: pulses.size,
        lastError,
      }
    }

    function visibility() {
      if (document.hidden) {
        if (raf) cancelAnimationFrame(raf)
        raf = 0
        lastDraw = 0
      } else ensureLoop()
    }

    function destroy() {
      if (destroyed) return
      stop()
      destroyed = true
      media.removeEventListener('change', sync)
      document.removeEventListener('visibilitychange', visibility)
      document.removeEventListener('scroll', invalidate, true)
      frame.removeEventListener('pointerover', pointerOver)
      frame.removeEventListener('pointerout', pointerOut)
      frame.removeEventListener('focusin', pointerOver)
      frame.removeEventListener('focusout', pointerOut)
      frame.removeEventListener('pointermove', move)
      frame.removeEventListener('pointerdown', press)
      frame.removeEventListener('click', click)
    }

    const resizeObserver = new ResizeObserver(invalidate)
    const pointerOver = event => hover(event, 1)
    const pointerOut = event => hover(event, 0)
    media.addEventListener('change', sync)
    document.addEventListener('visibilitychange', visibility)
    document.addEventListener('scroll', invalidate, true)
    frame.addEventListener('pointerover', pointerOver)
    frame.addEventListener('pointerout', pointerOut)
    frame.addEventListener('focusin', pointerOver)
    frame.addEventListener('focusout', pointerOut)
    frame.addEventListener('pointermove', move)
    frame.addEventListener('pointerdown', press)
    frame.addEventListener('click', click)

    return { sync, invalidate, pulse, openPanel, heatConnector, renderAt, debug, destroy }
  }

  return { create }
})
