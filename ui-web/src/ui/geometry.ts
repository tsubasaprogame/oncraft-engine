import { getRegisteredMinimumSize } from './registryConstraints'
import { canShareRuntimeSpace, GRID_COLUMNS, GRID_ROWS } from './schema'
import type { LayoutItem } from './schema'

export interface RglLayoutGeometry {
  i: string
  x: number
  y: number
  w: number
  h: number
  minW?: number
  minH?: number
}

export const clampItem = (item: LayoutItem, parent: LayoutItem | null = null): LayoutItem => {
  const bounds = parent ?? { x: 0, y: 0, width: GRID_COLUMNS, height: GRID_ROWS }
  const minimum = getRegisteredMinimumSize(item.kind, item.definitionId)
  const width = Math.max(minimum.minWidth, Math.min(bounds.width, Math.trunc(item.width)))
  const height = Math.max(minimum.minHeight, Math.min(bounds.height, Math.trunc(item.height)))
  return {
    ...item,
    width,
    height,
    x: Math.max(bounds.x, Math.min(bounds.x + bounds.width - width, Math.trunc(item.x))),
    y: Math.max(bounds.y, Math.min(bounds.y + bounds.height - height, Math.trunc(item.y))),
  }
}

export const itemsOverlap = (first: LayoutItem, second: LayoutItem): boolean => (
  first.x < second.x + second.width
  && first.x + first.width > second.x
  && first.y < second.y + second.height
  && first.y + first.height > second.y
)

const cloneItem = (item: LayoutItem): LayoutItem => ({
  ...item,
  ...(item.binding ? { binding: { ...item.binding } } : {}),
})

export const resolveRglCollisions = (
  layout: readonly RglLayoutGeometry[],
  items: readonly LayoutItem[],
  parentId: string | null,
  screenId?: string,
): LayoutItem[] => {
  const parent = parentId === null ? null : items.find((item) => item.id === parentId) ?? null
  const bounds = parent ?? { x: 0, y: 0, width: GRID_COLUMNS, height: GRID_ROWS }
  const requestedById = new Map(layout.map((geometry) => [geometry.i, geometry]))
  const result: LayoutItem[] = items.map(cloneItem)
  const placed: LayoutItem[] = result.filter((item) => (
    item.parentId === parentId && !item.hidden && !requestedById.has(item.id)
  ))

  for (let index = 0; index < result.length; index += 1) {
    const item = result[index]
    const requested = requestedById.get(item.id)
    if (!requested || item.parentId !== parentId || item.hidden) continue

    const originX = parent?.x ?? 0
    const originY = parent?.y ?? 0
    const clamped = clampItem({
      ...item,
      x: originX + requested.x,
      y: originY + requested.y,
      width: Math.max(requested.w, requested.minW ?? 1),
      height: Math.max(requested.h, requested.minH ?? 1),
    }, parent)
    const maxX = bounds.x + bounds.width - clamped.width
    const maxY = bounds.y + bounds.height - clamped.height
    const candidates: Array<{ x: number; y: number }> = []
    for (let y = clamped.y; y <= maxY; y += 1) {
      const startX = y === clamped.y ? clamped.x : bounds.x
      for (let x = startX; x <= maxX; x += 1) candidates.push({ x, y })
    }

    const free = candidates.find((candidate) => {
      const positioned = { ...clamped, ...candidate }
      return placed.every((other) => (
        canShareRuntimeSpace(screenId, positioned, other) || !itemsOverlap(positioned, other)
      ))
    })
    if (!free) return items.map(cloneItem)
    const positioned = { ...clamped, ...free }
    result[index] = positioned
    placed.push(positioned)
  }

  return result
}
