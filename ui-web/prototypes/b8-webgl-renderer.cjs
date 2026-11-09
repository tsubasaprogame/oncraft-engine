(function (root, factory) {
  const api = factory(root.B8RaceShaders)
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8WebGLRenderer = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function (shaders) {
  const ZERO_CONNECTOR = new Float32Array(8)
  const DEFAULT_POINTER = new Float32Array([0.5, 0.5, 0])
  const DEFAULT_STEEL = new Float32Array([47 / 255, 51 / 255, 56 / 255])
  const DEFAULT_BRASS = new Float32Array([164 / 255, 119 / 255, 66 / 255])
  const UNIFORM_NAMES = [
    'uRect', 'uResolution', 'uDpr', 'uTime', 'uAccent', 'uPhase', 'uIntensity',
    'uState', 'uEventAge', 'uKind', 'uEffect', 'uSteel', 'uBrass', 'uPointer',
  ]

  function compile(gl, type, source) {
    const shader = gl.createShader(type)
    gl.shaderSource(shader, source)
    gl.compileShader(shader)
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
      const log = gl.getShaderInfoLog(shader)
      gl.deleteShader(shader)
      throw new Error(`B8 shader compile: ${log}`)
    }
    return shader
  }

  function createProgram(gl) {
    const vertex = compile(gl, gl.VERTEX_SHADER, shaders.VERTEX_SOURCE)
    const fragment = compile(gl, gl.FRAGMENT_SHADER, shaders.FRAGMENT_SOURCE)
    const program = gl.createProgram()
    gl.attachShader(program, vertex)
    gl.attachShader(program, fragment)
    gl.linkProgram(program)
    const linked = gl.getProgramParameter(program, gl.LINK_STATUS)
    const log = gl.getProgramInfoLog(program)
    gl.deleteShader(vertex)
    gl.deleteShader(fragment)
    if (!linked) {
      gl.deleteProgram(program)
      throw new Error(`B8 shader link: ${log}`)
    }
    return program
  }

  function create({ canvas, onError = () => {} }) {
    let gl = null
    let program = null
    let vao = null
    let uniforms = null
    let width = 1
    let height = 1
    let dpr = 1
    let drawCalls = 0
    let disposed = false

    try {
      gl = canvas.getContext('webgl2', {
        alpha: true,
        premultipliedAlpha: false,
        antialias: false,
        powerPreference: 'low-power',
      })
      if (!gl) throw new Error('B8 WebGL2 unavailable')
      program = createProgram(gl)
      uniforms = Object.fromEntries(UNIFORM_NAMES.map(name => [name, gl.getUniformLocation(program, name)]))
      uniforms.uConnector = gl.getUniformLocation(program, 'uConnector[0]')
      vao = gl.createVertexArray()
      gl.bindVertexArray(vao)
      gl.useProgram(program)
      gl.enable(gl.BLEND)
      gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA)
      gl.enable(gl.SCISSOR_TEST)
      gl.clearColor(0, 0, 0, 0)
    } catch (error) {
      if (vao && gl) gl.deleteVertexArray(vao)
      if (program && gl) gl.deleteProgram(program)
      onError(error)
      throw error
    }

    function resize(nextWidth, nextHeight, nextDpr) {
      if (disposed) return dpr
      width = Math.max(1, nextWidth)
      height = Math.max(1, nextHeight)
      dpr = Math.min(1.5, Math.max(1, nextDpr || 1))
      const pixelWidth = Math.max(1, Math.round(width * dpr))
      const pixelHeight = Math.max(1, Math.round(height * dpr))
      if (canvas.width !== pixelWidth || canvas.height !== pixelHeight) {
        canvas.width = pixelWidth
        canvas.height = pixelHeight
      }
      gl.viewport(0, 0, canvas.width, canvas.height)
      return dpr
    }

    function render(frame) {
      if (disposed || gl.isContextLost()) return
      drawCalls = 0
      gl.clear(gl.COLOR_BUFFER_BIT)
      gl.useProgram(program)
      gl.bindVertexArray(vao)
      gl.uniform2f(uniforms.uResolution, width, height)
      gl.uniform1f(uniforms.uDpr, dpr)
      gl.uniform1f(uniforms.uTime, frame.time)
      for (const region of frame.regions) {
        if (!region || region.effect < 0 || region.width <= 0 || region.height <= 0) continue
        const x = Math.max(0, Math.floor(region.x * dpr))
        const y = Math.max(0, Math.floor((height - region.y - region.height) * dpr))
        const w = Math.min(canvas.width - x, Math.ceil(region.width * dpr))
        const h = Math.min(canvas.height - y, Math.ceil(region.height * dpr))
        if (w <= 0 || h <= 0) continue
        gl.scissor(x, y, w, h)
        gl.uniform4f(uniforms.uRect, region.x, region.y, region.width, region.height)
        gl.uniform3fv(uniforms.uAccent, region.color)
        gl.uniform1f(uniforms.uPhase, region.phase)
        gl.uniform1f(uniforms.uIntensity, Math.min(0.18, region.intensity * (1 + region.hover * 0.5 + region.open * 0.5)))
        gl.uniform2f(uniforms.uState, region.hover, region.open)
        gl.uniform1f(uniforms.uEventAge, region.eventAge)
        gl.uniform1i(uniforms.uKind, region.kind)
        gl.uniform1i(uniforms.uEffect, region.effect)
        gl.uniform4fv(uniforms.uConnector, region.connector || ZERO_CONNECTOR)
        gl.uniform3fv(uniforms.uSteel, region.steel || DEFAULT_STEEL)
        gl.uniform3fv(uniforms.uBrass, region.brass || DEFAULT_BRASS)
        gl.uniform3fv(uniforms.uPointer, region.pointer || DEFAULT_POINTER)
        gl.drawArrays(gl.TRIANGLES, 0, 3)
        drawCalls += 1
      }
    }

    function diagnostics() {
      return {
        programLinked: Boolean(program && gl.getProgramParameter(program, gl.LINK_STATUS)),
        glError: gl.getError(),
        drawCalls,
        dpr,
      }
    }

    function dispose() {
      if (disposed) return
      disposed = true
      if (vao) gl.deleteVertexArray(vao)
      if (program) gl.deleteProgram(program)
      vao = null
      program = null
    }

    return { resize, render, diagnostics, dispose }
  }

  return { create }
})
