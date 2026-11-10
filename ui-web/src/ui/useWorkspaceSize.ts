import { useLayoutEffect, useRef, useState } from 'react'
import { GRID_ROWS } from './schema'

export const GRID_MARGIN = 4
export const gridRowHeight = (height: number): number => (
  (height - (GRID_ROWS - 1) * GRID_MARGIN) / GRID_ROWS
)

export interface WorkspaceSize {
  containerRef: React.RefObject<HTMLDivElement | null>
  width: number
  rowHeight: number
  mounted: boolean
}

export function useWorkspaceSize(): WorkspaceSize {
  const containerRef = useRef<HTMLDivElement>(null)
  const [size, setSize] = useState({ width: 0, height: 0, mounted: false })

  useLayoutEffect(() => {
    const element = containerRef.current
    if (!element) return
    const observer = new ResizeObserver(([entry]) => {
      const width = Math.max(1, Math.round(entry.contentRect.width))
      const height = Math.max(1, Math.round(entry.contentRect.height))
      setSize({ width, height, mounted: true })
    })
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  return {
    containerRef,
    width: size.width,
    rowHeight: size.mounted ? gridRowHeight(size.height) : 0,
    mounted: size.mounted,
  }
}
