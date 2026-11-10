import { describe, expect, it } from 'vitest'
import { itemsOverlap } from './geometry'
import { initialLayoutState, layoutReducer } from './layoutReducer'
import { registryIds } from './registryIds'
import {
  GRID_COLUMNS,
  GRID_ROWS,
  INTERFACE_STORAGE_KEY,
  INTERFACE_VERSION,
  canShareRuntimeSpace,
  createDefaultInterfaceDocument,
  validateInterfaceDocument,
} from './schema'
import type { InterfaceDocumentV1, LayoutItem, RegistryIds } from './schema'

const panel = (id = 'panel-a', definitionId = 'space.bottom'): LayoutItem => ({
  id,
  kind: 'panel',
  definitionId,
  parentId: null,
  x: 2,
  y: 12,
  width: 12,
  height: 4,
  zIndex: 1,
  hidden: false,
})

const command = (id = 'command-a', definitionId = 'space.map'): LayoutItem => ({
  id,
  kind: 'command',
  definitionId,
  parentId: 'panel-a',
  x: 3,
  y: 13,
  width: 3,
  height: 1,
  zIndex: 2,
  hidden: false,
})

const documentWith = (...items: LayoutItem[]): InterfaceDocumentV1 => {
  const document = createDefaultInterfaceDocument()
  for (const screen of Object.values(document.screens)) screen.items = []
  document.screens.space.items = items
  return document
}

const planetModePanelIds = new Set(['equipment.shop', 'loadout.ship', 'market.commodities'])
const expectNoVisibleSiblingOverlaps = (document: InterfaceDocumentV1) => {
  for (const [screenId, screen] of Object.entries(document.screens)) {
    const visible = screen.items.filter((item) => !item.hidden)
    for (const [index, item] of visible.entries()) {
      for (const sibling of visible.slice(index + 1)) {
        if (item.parentId === sibling.parentId && !canShareRuntimeSpace(screenId, item, sibling)) {
          expect(itemsOverlap(item, sibling), `${screenId}: ${item.id} overlaps ${sibling.id}`).toBe(false)
        }
      }
    }
  }
}

const registryFor = (
  document: InterfaceDocumentV1,
  dynamicDefinitions?: ReadonlySet<string>,
  requiredDocument: InterfaceDocumentV1 = document,
): RegistryIds => {
  const items = Object.values(document.screens).flatMap((screen) => screen.items)
  const panels = new Set(items.filter((item) => item.kind === 'panel').map((item) => item.definitionId))
  const commands = new Set(items.filter((item) => item.kind === 'command').map((item) => item.definitionId))
  return {
    screens: new Set(Object.keys(document.screens)),
    panels,
    commands,
    bindings: new Set(items.flatMap((item) => item.binding
      ? [`${item.definitionId}:${item.binding.kind}:${item.binding.id}`]
      : [])),
    commandPanels: Object.fromEntries([...commands].map((id) => [id, [...panels]])),
    themes: new Set(['tactical', 'minimal']),
    dynamicDefinitions,
    requiredDocument,
  }
}

describe('versioned interface defaults', () => {
  it('exposes the exact version, storage key, grid, and default screens', () => {
    const document = createDefaultInterfaceDocument()
    expect(INTERFACE_VERSION).toBe(1)
    expect(INTERFACE_STORAGE_KEY).toBe('oncraft-ui-layout:v1')
    expect(GRID_COLUMNS).toBe(24)
    expect(GRID_ROWS).toBe(16)
    expect(document.version).toBe(1)
    expect(document.themeId).toBe('tactical')
    expect(Object.keys(document.screens)).toEqual([
      'space',
      'planet',
      'map',
      'communication',
      'scan',
      'prices',
      'pilotTrade',
    ])
    for (const screen of Object.values(document.screens)) {
      expect(screen.columns).toBe(24)
      expect(screen.rows).toBe(16)
      expect(screen.items.length).toBeGreaterThan(0)
    }
  })

  it('places end turn in the utility bar instead of the default space grid', () => {
    const document = createDefaultInterfaceDocument()

    expect(document.screens.space.items.find((item) => item.id === 'space-end-turn')?.hidden).toBe(true)
    expect(registryIds.commands.has('space.endTurn')).toBe(true)
  })

  it('has no visible sibling overlaps on any default screen', () => {
    const document = createDefaultInterfaceDocument()
    expectNoVisibleSiblingOverlaps(document)
    expect(validateInterfaceDocument(document, registryIds)).toEqual({ success: true, document })
  })

  it('gives mutually exclusive planet mode panels the full main workspace', () => {
    const document = createDefaultInterfaceDocument()
    const modePanels = document.screens.planet.items.filter((item) => planetModePanelIds.has(item.definitionId))
    expect(modePanels.map(({ id, x, y, width, height }) => ({ id, x, y, width, height }))).toEqual([
      { id: 'planet-equipment', x: 0, y: 4, width: 24, height: 12 },
      { id: 'planet-loadout', x: 0, y: 4, width: 24, height: 12 },
      { id: 'planet-market', x: 0, y: 4, width: 24, height: 12 },
    ])
    expect(validateInterfaceDocument(document, registryIds)).toEqual({ success: true, document })
  })

  it('lays out equipment stock in five-column rows inside the catalogue', () => {
    const stock = createDefaultInterfaceDocument().screens.planet.items
      .filter((item) => item.definitionId === 'equipment.selectModule')

    expect(stock.slice(0, 5).map((item) => item.y)).toEqual([6, 6, 6, 6, 6])
    expect(stock.slice(0, 5).map((item) => item.x)).toEqual([3, 6, 9, 12, 15])
    expect(stock.slice(0, 5).map((item) => [item.width, item.height])).toEqual(Array(5).fill([3, 3]))
    expect(stock[5]?.y).toBe(9)
  })

  it('places weapons in a compact two-row dock below the ship HUD', () => {
    const document = createDefaultInterfaceDocument()
    const items = document.screens.space.items
    const weapons = items.find((item) => item.id === 'space-weapons')!
    const context = items.find((item) => item.id === 'space-context-actions')!
    const hud = items.find((item) => item.id === 'space-hud')!
    const slots = items.filter((item) => item.definitionId === 'space.weaponSlot')
    const commands = items.filter((item) => item.parentId === weapons.id
      && item.kind === 'command'
      && item.definitionId !== 'space.weaponSlot')

    expect(weapons).toMatchObject({ x: 4, y: 14, width: 16, height: 2 })
    expect(context).toMatchObject({ x: 4, y: 10, width: 16, height: 2 })
    expect(hud).toMatchObject({ x: 0, y: 12, width: 24, height: 2 })
    expect(slots.map((item) => [item.x, item.y, item.width, item.height])).toEqual([
      [4, 14, 3, 1], [7, 14, 3, 1], [10, 14, 3, 1], [13, 14, 3, 1], [16, 14, 3, 1],
    ])
    expect(commands.map((item) => [item.x, item.y, item.width, item.height])).toEqual([
      [4, 15, 4, 1], [8, 15, 4, 1], [12, 15, 3, 1], [15, 15, 3, 1],
    ])
    expect(validateInterfaceDocument(document, registryIds)).toEqual({ success: true, document })
  })

  it('limits shared runtime space to the planet shell and distinct mode panels', () => {
    const document = createDefaultInterfaceDocument()
    const shell = document.screens.planet.items.find((item) => item.definitionId === 'planet.screen')!
    const [equipment, loadout, market] = document.screens.planet.items
      .filter((item) => planetModePanelIds.has(item.definitionId))
    expect(canShareRuntimeSpace('planet', shell, equipment)).toBe(true)
    expect(canShareRuntimeSpace('planet', equipment, loadout)).toBe(true)
    expect(canShareRuntimeSpace('planet', loadout, market)).toBe(true)
    expect(canShareRuntimeSpace('space', equipment, loadout)).toBe(false)
    expect(canShareRuntimeSpace('planet', equipment, equipment)).toBe(false)
    expect(canShareRuntimeSpace('planet', equipment, panel('other-panel'))).toBe(false)
  })

  it('restores every hidden command into valid collision-free geometry with one history entry', () => {
    const hiddenCommands = Object.entries(createDefaultInterfaceDocument().screens).flatMap(([screenId, screen]) => (
      screen.items.filter((item) => item.kind === 'command' && item.hidden).map((item) => ({ screenId, itemId: item.id }))
    ))
    expect(hiddenCommands.length).toBeGreaterThan(0)

    for (const { screenId, itemId } of hiddenCommands) {
      const document = createDefaultInterfaceDocument()
      const original = document.screens[screenId].items.find((item) => item.id === itemId)!
      const restored = layoutReducer(
        { ...initialLayoutState, present: document },
        { type: 'item/restore', screenId, itemId },
      )
      const restoredItem = restored.present.screens[screenId].items.find((item) => item.id === itemId)!
      expect(restored.notice, `${screenId}: ${itemId}`).toBeNull()
      expect(restoredItem.hidden, `${screenId}: ${itemId}`).toBe(false)
      expect(restored.past, `${screenId}: ${itemId}`).toHaveLength(1)
      expectNoVisibleSiblingOverlaps(restored.present)
      expect(validateInterfaceDocument(restored.present, registryIds)).toEqual({ success: true, document: restored.present })
      if (screenId === 'pilotTrade' && itemId === 'pilotTrade-cancel') {
        expect(restoredItem).not.toMatchObject({ x: original.x, y: original.y })
      }
    }
  })

  it('returns deep-fresh default documents', () => {
    const first = createDefaultInterfaceDocument()
    const second = createDefaultInterfaceDocument()
    const originalSpaceItems = structuredClone(second.screens.space.items)
    first.screens.space.items.push(panel())
    first.screens.space.items[0].x = 23
    first.themeId = 'minimal'
    expect(second.themeId).toBe('tactical')
    expect(second.screens.space.items).toEqual(originalSpaceItems)
    expect(first.screens.space).not.toBe(second.screens.space)
    expect(first.screens.space.items[0]).not.toBe(second.screens.space.items[0])
  })
})

describe('strict interface validation', () => {
  it('accepts a valid static command and returns the validated document', () => {
    const document = documentWith(panel(), command())
    expect(validateInterfaceDocument(document, registryFor(document))).toEqual({
      success: true,
      document,
    })
  })

  it('rejects malformed roots and screen structures without a partial document', () => {
    const document = documentWith(panel(), command())
    const registry = registryFor(document)
    expect(validateInterfaceDocument(null, registry)).toEqual({
      success: false,
      error: 'Некорректная структура файла интерфейса',
    })
    expect(validateInterfaceDocument([], registry)).toEqual({
      success: false,
      error: 'Некорректная структура файла интерфейса',
    })
    expect(validateInterfaceDocument({ ...document, screens: [] }, registry)).toEqual({
      success: false,
      error: 'Некорректная структура файла интерфейса',
    })
    expect(validateInterfaceDocument({
      ...document,
      screens: { ...document.screens, space: { columns: 12, rows: 16, items: [] } },
    }, registry)).toEqual({
      success: false,
      error: 'Некорректная структура файла интерфейса',
    })
  })

  it('rejects unsupported versions and unknown themes', () => {
    const document = documentWith(panel(), command())
    const registry = registryFor(document)
    expect(validateInterfaceDocument({ ...document, version: 2 }, registry)).toEqual({
      success: false,
      error: 'Неподдерживаемая версия интерфейса',
    })
    expect(validateInterfaceDocument({ ...document, themeId: 'unknown' }, registry)).toEqual({
      success: false,
      error: 'Неизвестная тема интерфейса',
    })
  })

  it('rejects unknown screens, panels, and commands', () => {
    const document = documentWith(panel(), command())
    const registry = registryFor(document)
    expect(validateInterfaceDocument({
      ...document,
      screens: { ...document.screens, unknown: { columns: 24, rows: 16, items: [] } },
    }, registry)).toEqual({ success: false, error: 'Неизвестный экран интерфейса' })

    const unknownCommand = documentWith(panel(), command())
    unknownCommand.screens.space.items[1].definitionId = 'unknown.command'
    expect(validateInterfaceDocument(unknownCommand, registry)).toEqual({
      success: false,
      error: 'Неизвестная панель или кнопка',
    })
  })

  it('validates dynamic bindings using only the canonical registry key', () => {
    const first = {
      ...command('commodity-1', 'market.commodity'),
      binding: { kind: 'commodity' as const, id: 'water' },
    }
    const second = {
      ...command('commodity-2', 'market.commodity'),
      binding: { kind: 'commodity' as const, id: 'food' },
      x: 7,
    }
    const document = documentWith(panel(), first, second)
    const registry = registryFor(document)
    expect(validateInterfaceDocument(document, registry)).toEqual({ success: true, document })

    const unknownBinding = documentWith(panel(), first, {
      ...second,
      binding: { kind: 'commodity', id: 'unknown' },
    })
    expect(validateInterfaceDocument(unknownBinding, registry)).toEqual({
      success: false,
      error: 'Неизвестная привязка кнопки',
    })
  })

  it('rejects malformed and static bindings and missing dynamic bindings', () => {
    const staticWithBinding = documentWith(panel(), {
      ...command(),
      binding: { kind: 'slot', id: '1' },
    })
    const staticRegistry = registryFor(staticWithBinding)
    staticRegistry.bindings = new Set()
    expect(validateInterfaceDocument(staticWithBinding, staticRegistry)).toEqual({
      success: false,
      error: 'Неизвестная привязка кнопки',
    })

    const malformed = documentWith(panel(), command())
    malformed.screens.space.items[1].binding = { kind: 'invalid', id: '1' } as unknown as LayoutItem['binding']
    expect(validateInterfaceDocument(malformed, registryFor(malformed))).toEqual({
      success: false,
      error: 'Неизвестная привязка кнопки',
    })

    const dynamicWithoutBinding = documentWith(panel(), command('dynamic', 'market.commodity'))
    const registry = registryFor(dynamicWithoutBinding, new Set(['market.commodity']))
    expect(validateInterfaceDocument(dynamicWithoutBinding, registry)).toEqual({
      success: false,
      error: 'Неизвестная привязка кнопки',
    })
  })

  it('enforces document-wide item IDs and unique static command instances per screen', () => {
    const duplicateId = documentWith(panel(), command(), command('command-a', 'space.other'))
    expect(validateInterfaceDocument(duplicateId, registryFor(duplicateId))).toEqual({
      success: false,
      error: 'Повторяющийся идентификатор элемента',
    })

    const crossScreenDuplicate = documentWith(panel(), command())
    crossScreenDuplicate.screens.planet.items = [{ ...command('command-b', 'space.other'), parentId: null }]
    crossScreenDuplicate.screens.planet.items[0].id = 'command-a'
    expect(validateInterfaceDocument(crossScreenDuplicate, registryFor(crossScreenDuplicate))).toEqual({
      success: false,
      error: 'Повторяющийся идентификатор элемента',
    })

    const duplicateStatic = documentWith(panel(), command(), command('command-b'))
    expect(validateInterfaceDocument(duplicateStatic, registryFor(duplicateStatic))).toEqual({
      success: false,
      error: 'Повторяющийся идентификатор элемента',
    })
  })

  it('permits distinct dynamic instances but rejects a repeated canonical binding', () => {
    const first = {
      ...command('slot-1', 'ship.weapon'),
      binding: { kind: 'slot' as const, id: '1' },
    }
    const second = {
      ...command('slot-2', 'ship.weapon'),
      binding: { kind: 'slot' as const, id: '2' },
      x: 7,
    }
    const valid = documentWith(panel(), first, second)
    expect(validateInterfaceDocument(valid, registryFor(valid, new Set(['ship.weapon'])))).toEqual({
      success: true,
      document: valid,
    })

    const duplicate = documentWith(panel(), first, { ...second, binding: first.binding })
    expect(validateInterfaceDocument(duplicate, registryFor(duplicate, new Set(['ship.weapon'])))).toEqual({
      success: false,
      error: 'Повторяющийся идентификатор элемента',
    })
  })

  it.each([
    { x: -1 },
    { y: 1.5 },
    { width: 0 },
    { height: Number.NaN },
    { x: 22, width: 3 },
  ])('rejects invalid geometry: %s', (geometry) => {
    const document = documentWith(panel(), { ...command(), ...geometry })
    expect(validateInterfaceDocument(document, registryFor(document))).toEqual({
      success: false,
      error: 'Некорректные координаты или размеры',
    })
  })

  it('rejects geometry below the real registry minimums', () => {
    const document = createDefaultInterfaceDocument()
    const radar = document.screens.space.items.find((item) => item.id === 'space-radar')!
    radar.width = 4
    radar.height = 4
    expect(validateInterfaceDocument(document, registryIds)).toEqual({
      success: false,
      error: 'Некорректные координаты или размеры',
    })
  })

  it('rejects overlapping visible siblings with the concrete geometry error', () => {
    const document = documentWith(
      panel(),
      command('command-a', 'space.map'),
      command('command-b', 'space.other'),
    )
    expect(validateInterfaceDocument(document, registryFor(document))).toEqual({
      success: false,
      error: 'Некорректные координаты или размеры',
    })
  })

  it('accepts parent-child intersections and identical rectangles in different scopes', () => {
    const parentChild = documentWith(panel(), {
      ...command(),
      x: 2,
      y: 12,
      width: 12,
      height: 4,
    })
    expect(validateInterfaceDocument(parentChild, registryFor(parentChild))).toEqual({
      success: true,
      document: parentChild,
    })

    const differentScopes = documentWith(
      { ...panel('panel-a'), hidden: true },
      { ...panel('panel-b'), hidden: true },
      command('command-a', 'space.map'),
      { ...command('command-b', 'space.other'), parentId: 'panel-b' },
    )
    expect(validateInterfaceDocument(differentScopes, registryFor(differentScopes))).toEqual({
      success: true,
      document: differentScopes,
    })
  })

  it('rejects missing, non-panel, cross-screen, and non-allowlisted parents', () => {
    const missing = documentWith(panel(), { ...command(), parentId: 'missing' })
    expect(validateInterfaceDocument(missing, registryFor(missing))).toEqual({
      success: false,
      error: 'Некорректная родительская панель',
    })

    const commandParent = documentWith(panel(), command(), { ...command('command-b', 'space.other'), parentId: 'command-a' })
    expect(validateInterfaceDocument(commandParent, registryFor(commandParent))).toEqual({
      success: false,
      error: 'Некорректная родительская панель',
    })

    const crossScreen = documentWith(panel(), command())
    crossScreen.screens.planet.items = [panel('panel-b'), { ...command('command-b', 'space.other'), parentId: 'panel-a' }]
    expect(validateInterfaceDocument(crossScreen, registryFor(crossScreen))).toEqual({
      success: false,
      error: 'Некорректная родительская панель',
    })

    const notAllowlisted = documentWith(panel(), command())
    const registry = registryFor(notAllowlisted)
    registry.commandPanels = { 'space.map': [] }
    expect(validateInterfaceDocument(notAllowlisted, registry)).toEqual({
      success: false,
      error: 'Некорректная родительская панель',
    })
  })

  it('requires every default static and bound dynamic command, including hidden ones', () => {
    const required = documentWith(panel(), command(), {
      ...command('slot-1', 'ship.weapon'),
      binding: { kind: 'slot', id: '1' },
      hidden: true,
    })
    const registry = registryFor(required, new Set(['ship.weapon']), required)
    expect(validateInterfaceDocument(required, registry)).toEqual({ success: true, document: required })

    const missingStatic = documentWith(panel(), required.screens.space.items[2])
    expect(validateInterfaceDocument(missingStatic, registry)).toEqual({
      success: false,
      error: 'Отсутствует обязательная команда',
    })

    const missingDynamic = documentWith(panel(), command())
    expect(validateInterfaceDocument(missingDynamic, registry)).toEqual({
      success: false,
      error: 'Отсутствует обязательная команда',
    })
  })
})
