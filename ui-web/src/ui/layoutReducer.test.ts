import { describe, expect, it } from 'vitest'
import { clampItem, resolveRglCollisions } from './geometry'
import { createDefaultInterfaceDocument } from './schema'
import type { LayoutItem } from './schema'
import { initialLayoutState, layoutReducer } from './layoutReducer'
import type { LayoutState } from './layoutReducer'

const panel = (id = 'panel-a'): LayoutItem => ({
  id,
  kind: 'panel',
  definitionId: 'space.bottom',
  parentId: null,
  x: 2,
  y: 12,
  width: 12,
  height: 4,
  zIndex: 1,
  hidden: false,
})

const command = (id = 'command-a', parentId: string | null = 'panel-a'): LayoutItem => ({
  id,
  kind: 'command',
  definitionId: 'space.map',
  parentId,
  x: 3,
  y: 13,
  width: 3,
  height: 1,
  zIndex: 2,
  hidden: false,
})

const screenWithChildren = (): LayoutState => {
  const document = createDefaultInterfaceDocument()
  document.screens.space.items = [panel(), command()]
  return { ...initialLayoutState, present: document }
}

const expectRejected = (state: LayoutState, result: LayoutState) => {
  expect({ ...result, notice: null }).toEqual({ ...state, notice: null })
  expect(result.notice).toEqual(expect.any(String))
}

describe('absolute geometry and scoped collisions', () => {
  it('clamps items to the workspace using exact integer geometry', () => {
    expect(clampItem({ ...panel(), x: -4.8, y: 20.2, width: 30, height: 20 })).toMatchObject({
      x: 0,
      y: 0,
      width: 24,
      height: 16,
    })
    expect(clampItem({ ...command(), x: 5.9, y: 8.9, width: 2.9, height: 1.9 })).toMatchObject({
      x: 5,
      y: 8,
      width: 3,
      height: 1,
    })
  })

  it('clamps children to their parent rectangle in absolute coordinates', () => {
    const parent = { ...panel(), x: 5, y: 5, width: 6, height: 4 }
    expect(clampItem({ ...command(), x: 0, y: 20, width: 8, height: 3 }, parent)).toMatchObject({
      x: 5,
      y: 6,
      width: 6,
      height: 3,
    })
  })

  it('allows a child to intersect its own parent', () => {
    const parent = { ...panel(), x: 2, y: 2, width: 6, height: 4 }
    const child = { ...command(), x: 3, y: 3, width: 3, height: 1 }
    const result = resolveRglCollisions(
      [{ i: child.id, x: 1, y: 1, w: 3, h: 1 }],
      [parent, child],
      parent.id,
    )
    expect(result.find((item) => item.id === child.id)).toMatchObject({ x: 3, y: 3 })
  })

  it('resolves overlapping siblings by scanning left-to-right and top-to-bottom', () => {
    const first = { ...command('first', null), x: 0, y: 0, width: 3, height: 2 }
    const second = { ...command('second', null), x: 5, y: 5, width: 3, height: 2 }
    const result = resolveRglCollisions(
      [
        { i: first.id, x: 0, y: 0, w: 3, h: 2 },
        { i: second.id, x: 0, y: 0, w: 3, h: 2 },
      ],
      [first, second],
      null,
    )
    expect(result.find((item) => item.id === first.id)).toMatchObject({ x: 0, y: 0 })
    expect(result.find((item) => item.id === second.id)).toMatchObject({ x: 3, y: 0 })
  })

  it('does not collide identical coordinates in different parent scopes', () => {
    const firstParent = { ...panel('panel-a'), x: 1, y: 1, width: 6, height: 6 }
    const secondParent = { ...panel('panel-b'), x: 10, y: 1, width: 6, height: 6 }
    const first = { ...command('first', 'panel-a'), x: 2, y: 2, width: 3, height: 1 }
    const second = { ...command('second', 'panel-b'), x: 2, y: 2, width: 3, height: 1 }
    const items = [firstParent, secondParent, first, second]
    const result = resolveRglCollisions(
      [{ i: first.id, x: 1, y: 1, w: 3, h: 1 }],
      items,
      'panel-a',
    )
    expect(result).toStrictEqual(items)
  })

  it('uses structural RGL geometry and converts nested coordinates to absolute', () => {
    const parent = { ...panel(), x: 5, y: 5, width: 8, height: 6 }
    const child = { ...command(), x: 6, y: 6, width: 2, height: 1 }
    const result = resolveRglCollisions(
      [{ i: child.id, x: 3, y: 2, w: 2, h: 1, minW: 2, minH: 1 }],
      [parent, child],
      parent.id,
    )
    expect(result.find((item) => item.id === child.id)).toMatchObject({ x: 8, y: 7 })
  })
})

describe('layout history and parent movement', () => {
  it('moves children with their panel as one undoable operation', () => {
    const state = screenWithChildren()
    const moved = layoutReducer(state, { type: 'item/move', screenId: 'space', itemId: 'panel-a', x: 5, y: 10 })
    expect(moved.present.screens.space.items.map(({ id, x, y }) => ({ id, x, y }))).toEqual([
      { id: 'panel-a', x: 5, y: 10 },
      { id: 'command-a', x: 6, y: 11 },
    ])
    expect(moved.past).toHaveLength(1)
    expect(layoutReducer(moved, { type: 'history/undo' }).present).toEqual(state.present)
    expect(layoutReducer(moved, { type: 'history/undo' }).future).toHaveLength(1)
  })

  it('clamps geometry and preserves redo behavior', () => {
    const resized = layoutReducer(screenWithChildren(), {
      type: 'item/resize',
      screenId: 'space',
      itemId: 'panel-a',
      width: 30,
      height: 20,
    })
    expect(resized.present.screens.space.items[0]).toMatchObject({ x: 0, y: 0, width: 24, height: 16 })
    const undone = layoutReducer(resized, { type: 'history/undo' })
    expect(layoutReducer(undone, { type: 'history/redo' }).present).toEqual(resized.present)
  })

  it('caps history at 30 snapshots and clears redo after a new document change', () => {
    let state = screenWithChildren()
    for (let index = 0; index < 35; index += 1) {
      state = layoutReducer(state, {
        type: 'item/move',
        screenId: 'space',
        itemId: 'panel-a',
        x: index % 8,
        y: 10,
      })
    }
    expect(state.past).toHaveLength(30)
    const undone = layoutReducer(state, { type: 'history/undo' })
    expect(undone.future).toHaveLength(1)
    const changed = layoutReducer(undone, {
      type: 'item/move',
      screenId: 'space',
      itemId: 'panel-a',
      x: 9,
      y: 10,
    })
    expect(changed.future).toEqual([])
    expect(changed.past).toHaveLength(30)
  })

  it('allows 30 undos and discards the oldest snapshot on operation 31', () => {
    const initial = screenWithChildren()
    const operate = (state: LayoutState, index: number) => layoutReducer(state, {
      type: 'item/move',
      screenId: 'space',
      itemId: 'panel-a',
      x: index % 2,
      y: 10,
    })
    let afterThirty = initial
    for (let index = 0; index < 30; index += 1) afterThirty = operate(afterThirty, index)
    expect(afterThirty.past).toHaveLength(30)

    let undoneThirty = afterThirty
    for (let index = 0; index < 30; index += 1) undoneThirty = layoutReducer(undoneThirty, { type: 'history/undo' })
    expect(undoneThirty.present).toEqual(initial.present)
    expect(undoneThirty.past).toHaveLength(0)

    const afterThirtyOne = operate(afterThirty, 30)
    expect(afterThirtyOne.past).toHaveLength(30)
    let undoneAfterThirtyOne = afterThirtyOne
    for (let index = 0; index < 30; index += 1) {
      undoneAfterThirtyOne = layoutReducer(undoneAfterThirtyOne, { type: 'history/undo' })
    }
    expect(undoneAfterThirtyOne.present).toEqual(operate(initial, 0).present)
    expect(undoneAfterThirtyOne.past).toHaveLength(0)
    expect(layoutReducer(undoneAfterThirtyOne, { type: 'history/undo' })).toBe(undoneAfterThirtyOne)
  })

  it('does not create history for selection or editing toggles', () => {
    const moved = layoutReducer(screenWithChildren(), {
      type: 'item/move',
      screenId: 'space',
      itemId: 'panel-a',
      x: 5,
      y: 10,
    })
    const undone = layoutReducer(moved, { type: 'history/undo' })
    const selected = layoutReducer(undone, { type: 'item/select', itemId: 'command-a' })
    const toggled = layoutReducer(selected, { type: 'editing/toggle' })
    expect(selected).toMatchObject({ selectedItemId: 'command-a', editing: false })
    expect(toggled).toMatchObject({ selectedItemId: 'command-a', editing: true })
    expect(toggled.past).toBe(undone.past)
    expect(toggled.future).toBe(undone.future)
  })
  it('moves descendants of every panel displaced by keyboard push compaction', () => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel('panel-a'), x: 0, y: 0, width: 4, height: 4 },
      { ...command('child-a', 'panel-a'), x: 1, y: 1, width: 2, height: 1 },
      { ...panel('panel-b'), x: 4, y: 0, width: 4, height: 4 },
      { ...command('child-b-first', 'panel-b'), x: 5, y: 1, width: 2, height: 1 },
      { ...command('child-b-second', 'panel-b'), x: 5, y: 2, width: 2, height: 1 },
    ]
    const result = layoutReducer(state, {
      type: 'item/move',
      screenId: 'space',
      itemId: 'panel-a',
      x: 2,
      y: 0,
      push: true,
    })
    expect(result.present.screens.space.items.map(({ id, x, y }) => ({ id, x, y }))).toEqual([
      { id: 'panel-a', x: 2, y: 0 },
      { id: 'child-a', x: 3, y: 1 },
      { id: 'panel-b', x: 6, y: 0 },
      { id: 'child-b-first', x: 7, y: 1 },
      { id: 'child-b-second', x: 7, y: 2 },
    ])
    expect(result.past).toHaveLength(1)
    expect(layoutReducer(result, { type: 'history/undo' }).present).toEqual(state.present)
  })
})

describe('atomic bulk command restoration', () => {
  const congestedState = (width: number) => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel(), x: 1, y: 1, width, height: 1 },
      { ...command('occupant'), x: 1, y: 1, width: 3, height: 1 },
      { ...command('hidden-first'), x: 1, y: 1, width: 3, height: 1, hidden: true },
      { ...command('hidden-second'), x: 1, y: 1, width: 3, height: 1, hidden: true },
    ]
    return state
  }

  it('preserves the original document and history when complete restoration cannot fit', () => {
    const state = congestedState(4)
    const result = layoutReducer(state, { type: 'commands/restore', screenId: 'space' })
    expect(result.present).toEqual(state.present)
    expect(result.past).toBe(state.past)
    expect(result.future).toBe(state.future)
    expect(result.notice).toBe('Не все скрытые команды помещаются в доступную область')
  })

  it('commits successful bulk restoration as one history operation', () => {
    const state = congestedState(9)
    const result = layoutReducer(state, { type: 'commands/restore', screenId: 'space' })
    expect(result.present.screens.space.items.filter((item) => item.kind === 'command').every((item) => !item.hidden)).toBe(true)
    expect(result.past).toHaveLength(1)
    expect(result.notice).toBeNull()
    expect(layoutReducer(result, { type: 'history/undo' }).present).toEqual(state.present)
  })
})

describe('resize reflow and rejected operations', () => {
  it('reflows children into rows inside a resized panel as one operation', () => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel(), x: 2, y: 2, width: 8, height: 6 },
      { ...command('first'), x: 3, y: 3, width: 3, height: 2 },
      { ...command('second'), x: 6, y: 3, width: 3, height: 2 },
    ]
    const resized = layoutReducer(state, {
      type: 'item/resize',
      screenId: 'space',
      itemId: 'panel-a',
      width: 4,
      height: 6,
    })
    expect(resized.present.screens.space.items.map(({ id, x, y }) => ({ id, x, y }))).toEqual([
      { id: 'panel-a', x: 2, y: 2 },
      { id: 'first', x: 2, y: 2 },
      { id: 'second', x: 2, y: 4 },
    ])
    expect(resized.past).toHaveLength(1)
    expect(layoutReducer(resized, { type: 'history/undo' }).present).toEqual(state.present)
  })

  it('rejects a panel resize when children cannot fit and changes only notice', () => {
    const state = screenWithChildren()
    const result = layoutReducer(state, {
      type: 'item/resize',
      screenId: 'space',
      itemId: 'panel-a',
      width: 2,
      height: 1,
    })
    expectRejected(state, result)
  })

  it('rejects unknown targets without adding history', () => {
    const state = screenWithChildren()
    const result = layoutReducer(state, {
      type: 'item/move',
      screenId: 'space',
      itemId: 'missing',
      x: 5,
      y: 5,
    })
    expectRejected(state, result)
  })
})

describe('reparenting, RGL commits, and required command restoration', () => {
  it('reparents to an absolute drop point and resolves only new siblings', () => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel('panel-a'), definitionId: 'space.hud', x: 0, y: 1, width: 12, height: 6 },
      { ...panel('panel-b'), definitionId: 'space.hud', x: 12, y: 1, width: 12, height: 8 },
      { ...command('first', 'panel-a'), x: 1, y: 2, width: 3, height: 1 },
      { ...command('second', 'panel-b'), x: 13, y: 2, width: 3, height: 1 },
    ]
    const result = layoutReducer(state, {
      type: 'item/reparent',
      screenId: 'space',
      itemId: 'first',
      parentId: 'panel-b',
      x: 13,
      y: 2,
    })
    expect(result.present.screens.space.items.find((item) => item.id === 'first')).toMatchObject({
      parentId: 'panel-b',
      x: 16,
      y: 2,
    })
    expect(result.present.screens.space.items.find((item) => item.id === 'second')).toMatchObject({ x: 13, y: 2 })
    expect(result.past).toHaveLength(1)
  })

  it('commits nested RGL coordinates as absolute geometry with one history entry', () => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel(), x: 5, y: 5, width: 8, height: 6 },
      { ...command(), x: 6, y: 6, width: 3, height: 1 },
    ]
    const result = layoutReducer(state, {
      type: 'rgl/commit',
      screenId: 'space',
      parentId: 'panel-a',
      layout: [{ i: 'command-a', x: 2, y: 1, w: 3, h: 1 }],
    })
    expect(result.present.screens.space.items[1]).toMatchObject({ x: 7, y: 6, width: 3, height: 1 })
    expect(result.past).toHaveLength(1)
  })

  it('rejects an incompatible reparent without document or history changes', () => {
    const state = { ...initialLayoutState, present: createDefaultInterfaceDocument() }
    const before = state.present
    const result = layoutReducer(state, {
      type: 'item/reparent',
      screenId: 'space',
      itemId: 'space-weapons-toggle',
      parentId: 'space-radar',
      x: 19,
      y: 0,
    })
    expect(result.present).toBe(before)
    expect(result.past).toBe(state.past)
    expect(result.future).toBe(state.future)
    expect(result.notice).toBe('Некорректная родительская панель')
  })

  it('accepts a compatible reparent through the same central registry rule', () => {
    const state = { ...initialLayoutState, present: createDefaultInterfaceDocument() }
    const result = layoutReducer(state, {
      type: 'item/reparent',
      screenId: 'space',
      itemId: 'space-weapons-toggle',
      parentId: 'space-hud',
      x: 6,
      y: 13,
    })
    expect(result.notice).toBeNull()
    expect(result.present.screens.space.items.find((item) => item.id === 'space-weapons-toggle')?.parentId).toBe('space-hud')
    expect(result.past).toHaveLength(1)
  })

  it('clamps reducer resize to registered panel minimums without invalid autosave geometry', () => {
    const state = { ...initialLayoutState, present: createDefaultInterfaceDocument() }
    const result = layoutReducer(state, {
      type: 'item/resize',
      screenId: 'space',
      itemId: 'space-radar',
      width: 1,
      height: 1,
    })
    expect(result.present.screens.space.items.find((item) => item.id === 'space-radar')).toMatchObject({ width: 5, height: 5 })
  })

  it('restores a hidden required command with its dynamic binding and collision-safe geometry', () => {
    const state = screenWithChildren()
    state.present.screens.space.items = [
      { ...panel(), x: 1, y: 1, width: 8, height: 6 },
      {
        ...command('slot-1'),
        definitionId: 'ship.weapon',
        binding: { kind: 'slot', id: '1' },
        x: 2,
        y: 2,
        width: 2,
        height: 1,
        hidden: true,
      },
      { ...command('occupant'), x: 2, y: 2, width: 2, height: 1 },
    ]
    const restored = layoutReducer(state, { type: 'item/restore', screenId: 'space', itemId: 'slot-1' })
    const required = restored.present.screens.space.items.find((item) => item.id === 'slot-1')
    expect(required).toMatchObject({
      hidden: false,
      binding: { kind: 'slot', id: '1' },
      x: 4,
      y: 2,
    })
    expect(restored.past).toHaveLength(1)
    const hidden = layoutReducer(restored, { type: 'item/hide', screenId: 'space', itemId: 'slot-1' })
    expect(hidden.present.screens.space.items.find((item) => item.id === 'slot-1')?.hidden).toBe(true)
    expect(layoutReducer(hidden, { type: 'history/undo' }).present).toEqual(restored.present)
  })
})
