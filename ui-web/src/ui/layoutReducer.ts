import { clampItem, itemsOverlap, resolveRglCollisions } from './geometry'
import type { RglLayoutGeometry } from './geometry'
import { getRegisteredMinimumSize, isCompatibleCommandPanel } from './registryConstraints'
import { canShareRuntimeSpace, createDefaultInterfaceDocument } from './schema'
import type { InterfaceDocumentV1, LayoutItem } from './schema'

export interface LayoutState {
  present: InterfaceDocumentV1
  past: InterfaceDocumentV1[]
  future: InterfaceDocumentV1[]
  editing: boolean
  selectedItemId: string | null
  notice: string | null
}

export type LayoutAction =
  | { type: 'item/move'; screenId: string; itemId: string; x: number; y: number; push?: boolean }
  | { type: 'item/resize'; screenId: string; itemId: string; width: number; height: number }
  | { type: 'item/reparent'; screenId: string; itemId: string; parentId: string | null; x: number; y: number }
  | { type: 'item/hide'; screenId: string; itemId: string }
  | { type: 'item/restore'; screenId: string; itemId: string }
  | { type: 'item/select'; itemId: string | null }
  | { type: 'commands/restore'; screenId: string }
  | { type: 'screen/reset'; screenId: string }
  | { type: 'interface/reset' }
  | { type: 'document/import'; document: InterfaceDocumentV1 }
  | { type: 'theme/set'; themeId: InterfaceDocumentV1['themeId'] }
  | { type: 'persistence/error'; error: string }
  | { type: 'rgl/commit'; screenId: string; parentId: string | null; layout: readonly RglLayoutGeometry[] }
  | { type: 'editing/toggle' }
  | { type: 'history/undo' }
  | { type: 'history/redo' }

export const initialLayoutState: LayoutState = {
  present: createDefaultInterfaceDocument(),
  past: [],
  future: [],
  editing: false,
  selectedItemId: null,
  notice: null,
}

const cloneDocument = (document: InterfaceDocumentV1): InterfaceDocumentV1 => ({
  ...document,
  screens: Object.fromEntries(Object.entries(document.screens).map(([screenId, screen]) => [
    screenId,
    {
      ...screen,
      items: screen.items.map((item) => ({
        ...item,
        ...(item.binding ? { binding: { ...item.binding } } : {}),
      })),
    },
  ])),
})

const reject = (state: LayoutState, notice = 'Невозможно изменить раскладку интерфейса'): LayoutState => ({
  ...state,
  notice,
})

const hasOverlaps = (screenId: string, items: readonly LayoutItem[]): boolean => {
  const visible = items.filter((item) => !item.hidden)
  return visible.some((item, index) => visible.slice(index + 1).some((other) => (
    item.parentId === other.parentId
    && !canShareRuntimeSpace(screenId, item, other)
    && itemsOverlap(item, other)
  )))
}

const commitItems = (
  state: LayoutState,
  screenId: string,
  items: LayoutItem[],
): LayoutState => {
  const screen = state.present.screens[screenId]
  if (hasOverlaps(screenId, items)) return reject(state, 'Элементы интерфейса не помещаются в доступную область')
  const present: InterfaceDocumentV1 = {
    ...state.present,
    screens: {
      ...state.present.screens,
      [screenId]: { ...screen, items },
    },
  }
  if (JSON.stringify(present) === JSON.stringify(state.present)) return { ...state, notice: null }
  return {
    ...state,
    present,
    past: [...state.past, cloneDocument(state.present)].slice(-30),
    future: [],
    notice: null,
  }
}

const commitDocument = (state: LayoutState, present: InterfaceDocumentV1): LayoutState => {
  if (JSON.stringify(present) === JSON.stringify(state.present)) return { ...state, notice: null }
  return {
    ...state,
    present,
    past: [...state.past, cloneDocument(state.present)].slice(-30),
    future: [],
    notice: null,
  }
}

const descendantsOf = (items: readonly LayoutItem[], itemId: string): Set<string> => {
  const descendants = new Set<string>()
  let changed = true
  while (changed) {
    changed = false
    for (const item of items) {
      if (item.parentId && (item.parentId === itemId || descendants.has(item.parentId)) && !descendants.has(item.id)) {
        descendants.add(item.id)
        changed = true
      }
    }
  }
  return descendants
}

const applyPanelMovement = (original: readonly LayoutItem[], resolved: LayoutItem[]): LayoutItem[] => {
  const deltas = new Map<string, { x: number; y: number }>()
  for (const panel of original.filter((item) => item.kind === 'panel')) {
    const moved = resolved.find((item) => item.id === panel.id)
    if (!moved) continue
    const delta = { x: moved.x - panel.x, y: moved.y - panel.y }
    if (delta.x === 0 && delta.y === 0) continue
    for (const descendantId of descendantsOf(original, panel.id)) {
      const current = deltas.get(descendantId) ?? { x: 0, y: 0 }
      deltas.set(descendantId, { x: current.x + delta.x, y: current.y + delta.y })
    }
  }
  return resolved.map((item) => {
    const delta = deltas.get(item.id)
    return delta ? { ...item, x: item.x + delta.x, y: item.y + delta.y } : item
  })
}

const reflowChildren = (items: LayoutItem[], parent: LayoutItem): LayoutItem[] | null => {
  const positions = new Map<string, { x: number; y: number; width: number; height: number }>()
  let x = parent.x
  let y = parent.y
  let rowHeight = 0
  for (const child of items.filter((item) => item.parentId === parent.id)) {
    const minimum = getRegisteredMinimumSize(child.kind, child.definitionId)
    const width = Math.max(minimum.minWidth, Math.trunc(child.width))
    const height = Math.max(minimum.minHeight, Math.trunc(child.height))
    if (width > parent.width || height > parent.height) return null
    if (x + width > parent.x + parent.width) {
      x = parent.x
      y += rowHeight
      rowHeight = 0
    }
    if (y + height > parent.y + parent.height) return null
    positions.set(child.id, { x, y, width, height })
    x += width
    rowHeight = Math.max(rowHeight, height)
  }
  return items.map((item) => {
    const position = positions.get(item.id)
    return position ? { ...item, ...position } : item
  })
}

const findTarget = (state: LayoutState, screenId: string, itemId: string) => {
  const screen = state.present.screens[screenId]
  const item = screen?.items.find((candidate) => candidate.id === itemId)
  return screen && item ? { screen, item, items: screen.items } : null
}

export const layoutReducer = (state: LayoutState, action: LayoutAction): LayoutState => {
  if (action.type === 'document/import') {
    return {
      ...state,
      present: cloneDocument(action.document),
      past: [...state.past, cloneDocument(state.present)].slice(-30),
      future: [],
      selectedItemId: null,
      notice: null,
    }
  }
  if (action.type === 'theme/set') {
    if (action.themeId === state.present.themeId) return state
    return {
      ...state,
      present: { ...state.present, themeId: action.themeId },
      notice: null,
    }
  }
  if (action.type === 'persistence/error') return { ...state, notice: action.error }
  if (action.type === 'item/select') return { ...state, selectedItemId: action.itemId, notice: null }
  if (action.type === 'editing/toggle') return { ...state, editing: !state.editing, notice: null }
  if (action.type === 'history/undo') {
    const previous = state.past.at(-1)
    if (!previous) return state
    return {
      ...state,
      present: cloneDocument(previous),
      past: state.past.slice(0, -1),
      future: [cloneDocument(state.present), ...state.future],
      notice: null,
    }
  }
  if (action.type === 'history/redo') {
    const next = state.future[0]
    if (!next) return state
    return {
      ...state,
      present: cloneDocument(next),
      past: [...state.past, cloneDocument(state.present)].slice(-30),
      future: state.future.slice(1),
      notice: null,
    }
  }

  if (action.type === 'interface/reset') return commitDocument(state, createDefaultInterfaceDocument())

  if (action.type === 'screen/reset') {
    const defaults = createDefaultInterfaceDocument()
    const screen = defaults.screens[action.screenId]
    if (!screen) return reject(state)
    return commitDocument(state, {
      ...state.present,
      screens: { ...state.present.screens, [action.screenId]: screen },
    })
  }

  if (action.type === 'commands/restore') {
    const screen = state.present.screens[action.screenId]
    if (!screen) return reject(state)
    let restored: LayoutState = { ...state, past: [], future: [] }
    for (const item of screen.items.filter((candidate) => candidate.kind === 'command' && candidate.hidden)) {
      const next = layoutReducer(restored, { type: 'item/restore', screenId: action.screenId, itemId: item.id })
      if (next.notice) return reject(state, 'Не все скрытые команды помещаются в доступную область')
      restored = next
    }
    return commitDocument(state, restored.present)
  }

  if (action.type === 'rgl/commit') {
    const screen = state.present.screens[action.screenId]
    if (!screen) return reject(state)
    if (action.parentId !== null && !screen.items.some((item) => item.id === action.parentId && item.kind === 'panel')) {
      return reject(state, 'Некорректная родительская панель')
    }
    return commitItems(state, action.screenId, resolveRglCollisions(
      action.layout,
      screen.items,
      action.parentId,
      action.screenId,
    ))
  }

  const target = findTarget(state, action.screenId, action.itemId)
  if (!target) return reject(state)
  const { item, items } = target

  if (action.type === 'item/hide') {
    return commitItems(state, action.screenId, items.map((candidate) => (
      candidate.id === item.id ? { ...candidate, hidden: true } : { ...candidate }
    )))
  }

  if (action.type === 'item/restore') {
    const requestedItems = items.map((candidate) => (
      candidate.id === item.id ? { ...candidate, hidden: false } : { ...candidate }
    ))
    const parent = item.parentId ? items.find((candidate) => candidate.id === item.parentId) ?? null : null
    const requested = requestedItems.find((candidate) => candidate.id === item.id)
    if (!requested) return reject(state)
    const clamped = clampItem(requested, parent)
    const withClamped = requestedItems.map((candidate) => candidate.id === item.id ? clamped : candidate)
    return commitItems(state, action.screenId, resolveRglCollisions(
      [{ i: item.id, x: clamped.x - (parent?.x ?? 0), y: clamped.y - (parent?.y ?? 0), w: clamped.width, h: clamped.height }],
      withClamped,
      item.parentId,
      action.screenId,
    ))
  }

  if (action.type === 'item/reparent') {
    const parent = action.parentId === null
      ? null
      : items.find((candidate) => candidate.id === action.parentId && candidate.kind === 'panel') ?? null
    if (item.kind !== 'command'
      || (action.parentId !== null && (!parent || !isCompatibleCommandPanel(item.definitionId, parent.definitionId)))) {
      return reject(state, 'Некорректная родительская панель')
    }
    const requested = clampItem({ ...item, parentId: action.parentId, x: action.x, y: action.y }, parent)
    const requestedItems = items.map((candidate) => candidate.id === item.id ? requested : { ...candidate })
    return commitItems(state, action.screenId, resolveRglCollisions(
      [{
        i: item.id,
        x: requested.x - (parent?.x ?? 0),
        y: requested.y - (parent?.y ?? 0),
        w: requested.width,
        h: requested.height,
      }],
      requestedItems,
      action.parentId,
      action.screenId,
    ))
  }

  if (action.type === 'item/move') {
    const parent = item.parentId ? items.find((candidate) => candidate.id === item.parentId) ?? null : null
    const requested = clampItem({ ...item, x: action.x, y: action.y }, parent)
    const requestedItems = items.map((candidate) => candidate.id === item.id ? requested : { ...candidate })
    const collisionItems = action.push
      ? [requested, ...requestedItems.filter((candidate) => candidate.id !== item.id)]
      : requestedItems
    const movementLayout = action.push
      ? collisionItems.filter((candidate) => candidate.parentId === item.parentId && !candidate.hidden).map((candidate) => ({
        i: candidate.id,
        x: candidate.x - (parent?.x ?? 0),
        y: candidate.y - (parent?.y ?? 0),
        w: candidate.width,
        h: candidate.height,
      }))
      : [{ i: item.id, x: requested.x - (parent?.x ?? 0), y: requested.y - (parent?.y ?? 0), w: requested.width, h: requested.height }]
    const collisionResult = resolveRglCollisions(movementLayout, collisionItems, item.parentId, action.screenId)
    const resolved = action.push
      ? items.map((candidate) => collisionResult.find((resolvedItem) => resolvedItem.id === candidate.id) ?? candidate)
      : collisionResult
    const moved = resolved.find((candidate) => candidate.id === item.id)
    if (!moved) return reject(state)
    return commitItems(state, action.screenId, applyPanelMovement(items, resolved))
  }

  if (action.type === 'item/resize') {
    const parent = item.parentId ? items.find((candidate) => candidate.id === item.parentId) ?? null : null
    const requested = clampItem({ ...item, width: action.width, height: action.height }, parent)
    const requestedItems = items.map((candidate) => candidate.id === item.id ? requested : { ...candidate })
    const resolved = resolveRglCollisions(
      [{ i: item.id, x: requested.x - (parent?.x ?? 0), y: requested.y - (parent?.y ?? 0), w: requested.width, h: requested.height }],
      requestedItems,
      item.parentId,
      action.screenId,
    )
    const resized = resolved.find((candidate) => candidate.id === item.id)
    if (!resized) return reject(state)
    if (item.kind !== 'panel') return commitItems(state, action.screenId, resolved)
    const reflowed = reflowChildren(resolved, resized)
    if (!reflowed) return reject(state, 'Размер недоступен: кнопки не помещаются в панель')
    return commitItems(state, action.screenId, reflowed)
  }

  return state
}
