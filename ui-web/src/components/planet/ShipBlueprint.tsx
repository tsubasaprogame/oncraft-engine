import { useEffect, useRef } from 'react'

const faces = [
  [[0, -78], [22, -24], [13, 8], [-13, 8], [-22, -24]],
  [[-22, -22], [-64, 14], [-51, 38], [-15, 20]],
  [[22, -22], [64, 14], [51, 38], [15, 20]],
  [[-15, 12], [-42, 48], [-30, 78], [-9, 54]],
  [[15, 12], [42, 48], [30, 78], [9, 54]],
  [[-13, 4], [13, 4], [19, 43], [9, 61], [-9, 61], [-19, 43]],
]

export function ShipBlueprint({ shipName }: { shipName: string }) {
  const canvasRef = useRef<HTMLCanvasElement>(null)

  useEffect(() => {
    if (import.meta.env.MODE === 'test') return
    const canvas = canvasRef.current
    const context = canvas?.getContext('2d')
    if (!canvas || !context) return
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
      || document.querySelector('[data-reduced-motion="true"]')
    let frame = 0
    let angle = .35
    const draw = () => {
      const width = canvas.width
      const height = canvas.height
      context.clearRect(0, 0, width, height)
      context.save()
      context.translate(width / 2, height / 2 + 4)
      const squash = .58 + Math.abs(Math.cos(angle)) * .42
      const styles = getComputedStyle(canvas)
      context.scale(squash, 1)
      faces.forEach((points, index) => {
        context.beginPath()
        points.forEach(([x, y], point) => point ? context.lineTo(x, y) : context.moveTo(x, y))
        context.closePath()
        const core = index === 5
        context.fillStyle = styles.getPropertyValue(core ? '--blueprint-fill-core' : '--blueprint-fill-face').trim()
        context.strokeStyle = styles.getPropertyValue(core ? '--blueprint-stroke-core' : '--blueprint-stroke-face').trim()
        context.lineWidth = 1.2
        context.fill()
        context.stroke()
      })
      context.restore()
      angle += .008
      if (!reduced) frame = requestAnimationFrame(draw)
    }
    draw()
    return () => cancelAnimationFrame(frame)
  }, [])

  return (
    <div className="ship-blueprint" aria-label={`Проекция корабля ${shipName}`}>
      <canvas ref={canvasRef} width={300} height={190} aria-hidden="true" />
      <span className="blueprint-axis axis-x" />
      <span className="blueprint-axis axis-y" />
      <small>ОСНАЩЕНИЕ / ПРОЕКЦИЯ 04</small>
    </div>
  )
}
