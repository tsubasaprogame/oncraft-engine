import { getRegisteredMinimumSize } from './registryConstraints'

export const INTERFACE_VERSION = 1 as const
export const INTERFACE_STORAGE_KEY = 'oncraft-ui-layout:v1'
export const GRID_COLUMNS = 24
export const GRID_ROWS = 16

export type ThemeId = 'tactical' | 'minimal'
export type LayoutItemKind = 'panel' | 'command'
export type CommandBindingKind = 'commodity' | 'module' | 'slot' | 'planetMode' | 'facility' | 'marketSide' | 'category'

export interface CommandBinding {
  kind: CommandBindingKind
  id: string
}

export interface LayoutItem {
  id: string
  kind: LayoutItemKind
  definitionId: string
  binding?: CommandBinding
  parentId: string | null
  x: number
  y: number
  width: number
  height: number
  zIndex: number
  hidden: boolean
}

export interface ScreenLayout {
  columns: typeof GRID_COLUMNS
  rows: typeof GRID_ROWS
  items: LayoutItem[]
}

export interface InterfaceDocumentV1 {
  version: typeof INTERFACE_VERSION
  themeId: ThemeId
  screens: Record<string, ScreenLayout>
}

export interface RegistryIds {
  screens: ReadonlySet<string>
  panels: ReadonlySet<string>
  commands: ReadonlySet<string>
  bindings: ReadonlySet<string>
  commandPanels: Readonly<Record<string, readonly string[]>>
  themes: ReadonlySet<ThemeId>
  dynamicDefinitions?: ReadonlySet<string>
  minSizes?: Readonly<Record<string, { minWidth: number; minHeight: number }>>
  requiredDocument?: InterfaceDocumentV1
}

export type ValidationResult =
  | { success: true; document: InterfaceDocumentV1 }
  | { success: false; error: string }

const BINDING_KINDS: ReadonlySet<string> = new Set([
  'commodity',
  'module',
  'slot',
  'planetMode',
  'facility',
  'marketSide',
  'category',
])

const failure = (error: string): ValidationResult => ({ success: false, error })
const isRecord = (value: unknown): value is Record<string, unknown> => (
  typeof value === 'object' && value !== null && !Array.isArray(value)
)
const isNonEmptyString = (value: unknown): value is string => typeof value === 'string' && value.length > 0

const canonicalBindingKey = (item: LayoutItem): string | null => item.binding
  ? `${item.definitionId}:${item.binding.kind}:${item.binding.id}`
  : null

const isDynamic = (item: LayoutItem, knownIds: RegistryIds): boolean => (
  knownIds.dynamicDefinitions?.has(item.definitionId)
  ?? [...knownIds.bindings].some((key) => key.startsWith(`${item.definitionId}:`))
)

const panelItem = (
  id: string,
  definitionId: string,
  x: number,
  y: number,
  width: number,
  height: number,
  hidden = false,
): LayoutItem => ({ id, kind: 'panel', definitionId, parentId: null, x, y, width, height, zIndex: 1, hidden })

const commandItem = (
  id: string,
  definitionId: string,
  parentId: string,
  x: number,
  y: number,
  width = 3,
  height = 1,
  hidden = false,
  binding?: CommandBinding,
): LayoutItem => ({
  id,
  kind: 'command',
  definitionId,
  ...(binding ? { binding } : {}),
  parentId,
  x,
  y,
  width,
  height,
  zIndex: 2,
  hidden,
})

const boundCommands = (
  idPrefix: string,
  definitionId: string,
  kind: CommandBindingKind,
  ids: readonly (string | number)[],
  parentId: string,
  x: number,
  y: number,
  width = 3,
  height = 1,
  columns = 1,
): LayoutItem[] => ids.map((id, index) => commandItem(
  `${idPrefix}-${id}`,
  definitionId,
  parentId,
  x + (index % columns) * width,
  y + Math.floor(index / columns) * height,
  width,
  height,
  false,
  { kind, id: String(id) },
))

const overlayItems = (screenId: string, definitionId: string): LayoutItem[] => {
  const panelId = `${screenId}-panel`
  return [
    panelItem(panelId, definitionId, 0, 0, 24, 16),
    commandItem(`${screenId}-close`, 'overlay.close', panelId, 22, 0, 2, 1),
    commandItem(`${screenId}-confirm`, 'overlay.confirm', panelId, 0, 15, 3, 1, true),
    commandItem(`${screenId}-cancel`, 'overlay.cancel', panelId, 3, 15, 3, 1, true),
  ]
}

const marketCommands = (idPrefix: string, parentId: string, y: number): LayoutItem[] => [
  ...boundCommands(`${idPrefix}-category`, 'market.selectCategory', 'category', ['all', 'food', 'industrial', 'luxury', 'restricted'], parentId, 0, y, 3, 1, 5),
  ...boundCommands(`${idPrefix}-commodity`, 'market.selectCommodity', 'commodity', ['food', 'medicine', 'parts', 'nanites'], parentId, 0, y + 1, 4, 2, 4),
  ...boundCommands(`${idPrefix}-side`, 'market.selectSide', 'marketSide', ['buy', 'sell'], parentId, 0, y + 3, 3, 1, 2),
  commandItem(`${idPrefix}-quantity`, 'market.quantity', parentId, 6, y + 3, 3, 1),
  commandItem(`${idPrefix}-quantity-slider`, 'market.quantitySlider', parentId, 15, y + 3, 5, 1),
  commandItem(`${idPrefix}-max`, 'market.max', parentId, 9, y + 3, 2, 1),
  commandItem(`${idPrefix}-confirm`, 'market.confirm', parentId, 11, y + 3, 4, 1),
]

export const createDefaultInterfaceDocument = (): InterfaceDocumentV1 => ({
  version: INTERFACE_VERSION,
  themeId: 'tactical',
  screens: {
    space: {
      columns: GRID_COLUMNS,
      rows: GRID_ROWS,
      items: [
        panelItem('space-screen', 'space.screen', 0, 0, 24, 16, true),
        panelItem('topbar-resources', 'topbar.resources', 0, 0, 19, 1),
        panelItem('space-radar', 'space.radar', 19, 0, 5, 5),
        panelItem('space-weapons', 'space.weapons', 4, 14, 16, 2),
        panelItem('space-context-actions', 'space.context', 4, 10, 16, 2),
        panelItem('space-context-weapon', 'space.weaponToggle', 20, 10, 4, 2),
        panelItem('space-hud', 'space.hud', 0, 12, 24, 2),
        commandItem('space-map', 'space.map', 'space-hud', 0, 13),
        commandItem('space-autopilot', 'space.autopilot', 'space-hud', 3, 13),
        commandItem('space-end-turn', 'space.endTurn', 'space-hud', 15, 13, 4, 1, true),
        ...boundCommands('space-weapon-slot', 'space.weaponSlot', 'slot', [0, 1, 2, 3, 4], 'space-weapons', 4, 14, 3, 1, 5),
        commandItem('space-weapons-assign-all', 'space.weaponAssignAll', 'space-weapons', 4, 15, 4, 1),
        commandItem('space-weapons-assign-unassigned', 'space.weaponAssignUnassigned', 'space-weapons', 8, 15, 4, 1),
        commandItem('space-weapons-clear', 'space.weaponClear', 'space-weapons', 12, 15, 3, 1),
        commandItem('space-weapons-clear-all', 'space.weaponClearAll', 'space-weapons', 15, 15, 3, 1),
        commandItem('context-route', 'space.route', 'space-context-actions', 4, 10),
        commandItem('space-communication', 'space.communication', 'space-context-actions', 7, 10),
        commandItem('space-scan', 'space.scan', 'space-context-actions', 10, 10),
        commandItem('context-prices', 'space.prices', 'space-context-actions', 13, 10),
        commandItem('context-land', 'space.land', 'space-context-actions', 16, 10),
        commandItem('context-route-confirm', 'space.routeConfirm', 'space-context-actions', 4, 11, 4, 1),
        commandItem('context-route-cancel', 'space.routeCancel', 'space-context-actions', 8, 11, 4, 1),
        commandItem('context-jump', 'space.jump', 'space-context-actions', 16, 11),
        commandItem('space-weapons-toggle', 'space.weapons', 'space-context-weapon', 20, 10),
      ],
    },
    planet: {
      columns: GRID_COLUMNS,
      rows: GRID_ROWS,
      items: [
        panelItem('planet-topbar-resources', 'topbar.resources', 0, 0, 24, 1),
        panelItem('planet-screen', 'planet.screen', 0, 1, 24, 15),
        panelItem('planet-equipment', 'equipment.shop', 0, 4, 24, 12),
        panelItem('planet-loadout', 'loadout.ship', 0, 4, 24, 12),
        panelItem('planet-market', 'market.commodities', 0, 4, 24, 12),
        ...boundCommands('planet-mode', 'planet.mode', 'planetMode', ['port', 'equipment', 'market', 'ship'], 'planet-screen', 0, 1, 4, 1, 4),
        ...boundCommands('planet-facility', 'planet.facility', 'facility', ['spaceport', 'bar', 'archive'], 'planet-screen', 0, 6, 4, 1, 1),
        commandItem('planet-takeoff', 'planet.takeoff', 'planet-screen', 20, 1),
        commandItem('planet-primary', 'planet.primary', 'planet-screen', 5, 15, 4, 1),
        commandItem('planet-diagnostics', 'planet.diagnostics', 'planet-screen', 9, 15, 3, 1),
        commandItem('planet-dialogue', 'planet.dialogue', 'planet-screen', 16, 1, 4, 1),
        commandItem('planet-archive', 'planet.archive', 'planet-screen', 12, 15, 3, 1),
        commandItem('planet-city-route', 'planet.cityRoute', 'planet-screen', 19, 14, 5, 1),
        ...boundCommands('planet-module', 'equipment.selectModule', 'module', ['laser-mk2', 'missile-mk1', 'pulse-mk1', 'laser-mk1', 'scanner-mk1', 'engine-mk2', 'laser-mk3', 'scanner-mk2', 'engine-mk3', 'pulse-mk2'], 'planet-equipment', 3, 6, 3, 3, 5),
        commandItem('planet-equipment-buy', 'equipment.buy', 'planet-equipment', 18, 15, 6, 1),
        commandItem('planet-open-loadout', 'equipment.openLoadout', 'planet-equipment', 0, 15, 4, 1),
        ...boundCommands('planet-equipment-category', 'equipment.selectCategory', 'category', ['all', 'weapon', 'scanner', 'engine'], 'planet-equipment', 0, 8, 3, 1, 1),
        ...boundCommands('planet-loadout-slot', 'loadout.selectSlot', 'slot', ['weapon-1', 'weapon-2', 'weapon-3', 'weapon-4', 'weapon-5', 'scanner', 'engine'], 'planet-loadout', 0, 8, 3, 1, 7),
        ...boundCommands('planet-loadout-module', 'loadout.selectModule', 'module', ['laser-mk2', 'missile-mk1', 'pulse-mk1', 'laser-mk1', 'scanner-mk1', 'engine-mk2', 'laser-mk3', 'scanner-mk2', 'engine-mk3', 'pulse-mk2'], 'planet-loadout', 0, 9, 4, 1, 6),
        commandItem('planet-loadout-install', 'loadout.install', 'planet-loadout', 0, 11, 4, 1),
        ...marketCommands('planet-market', 'planet-market', 12),
      ],
    },
    map: { columns: GRID_COLUMNS, rows: GRID_ROWS, items: overlayItems('map', 'overlay.map') },
    communication: { columns: GRID_COLUMNS, rows: GRID_ROWS, items: overlayItems('communication', 'overlay.communication') },
    scan: { columns: GRID_COLUMNS, rows: GRID_ROWS, items: overlayItems('scan', 'overlay.scan') },
    prices: { columns: GRID_COLUMNS, rows: GRID_ROWS, items: overlayItems('prices', 'overlay.prices') },
    pilotTrade: {
      columns: GRID_COLUMNS,
      rows: GRID_ROWS,
      items: [
        ...overlayItems('pilotTrade', 'overlay.pilotTrade'),
        ...marketCommands('pilot-market', 'pilotTrade-panel', 12),
      ],
    },
  },
})

const validateBinding = (item: LayoutItem, knownIds: RegistryIds): boolean => {
  const dynamic = isDynamic(item, knownIds)
  if (item.kind !== 'command') return item.binding === undefined
  if (!dynamic) return item.binding === undefined
  if (!item.binding) return false
  return knownIds.bindings.has(canonicalBindingKey(item) ?? '')
}

const hasValidGeometry = (item: LayoutItem, knownIds: RegistryIds): boolean => {
  const minimum = knownIds.minSizes?.[`${item.kind}:${item.definitionId}`]
    ?? getRegisteredMinimumSize(item.kind, item.definitionId)
  return Number.isInteger(item.x)
    && Number.isInteger(item.y)
    && Number.isInteger(item.width)
    && Number.isInteger(item.height)
    && Number.isInteger(item.zIndex)
    && item.x >= 0
    && item.y >= 0
    && item.width >= minimum.minWidth
    && item.height >= minimum.minHeight
    && item.zIndex >= 0
    && item.x + item.width <= GRID_COLUMNS
    && item.y + item.height <= GRID_ROWS
}

const DOCUMENT_FIELDS = new Set(['version', 'themeId', 'screens'])
const SCREEN_FIELDS = new Set(['columns', 'rows', 'items'])
const ITEM_FIELDS = new Set(['id', 'kind', 'definitionId', 'binding', 'parentId', 'x', 'y', 'width', 'height', 'zIndex', 'hidden'])
const BINDING_FIELDS = new Set(['kind', 'id'])
const PLANET_MODE_PANELS = new Set(['equipment.shop', 'loadout.ship', 'market.commodities'])
export const canShareRuntimeSpace = (screenId: string | undefined, first: LayoutItem, second: LayoutItem): boolean => (
  screenId === 'planet'
  && first.kind === 'panel'
  && second.kind === 'panel'
  && first.parentId === null
  && second.parentId === null
  && first.definitionId !== second.definitionId
  && (first.definitionId === 'planet.screen' || PLANET_MODE_PANELS.has(first.definitionId))
  && (second.definitionId === 'planet.screen' || PLANET_MODE_PANELS.has(second.definitionId))
)

const hasOnlyFields = (value: Record<string, unknown>, fields: ReadonlySet<string>): boolean => (
  Object.keys(value).every((field) => fields.has(field))
)

const parseItem = (value: unknown): LayoutItem | null => {
  if (!isRecord(value) || !hasOnlyFields(value, ITEM_FIELDS)) return null
  if (!isNonEmptyString(value.id)
    || (value.kind !== 'panel' && value.kind !== 'command')
    || !isNonEmptyString(value.definitionId)
    || (value.parentId !== null && !isNonEmptyString(value.parentId))
    || typeof value.x !== 'number'
    || typeof value.y !== 'number'
    || typeof value.width !== 'number'
    || typeof value.height !== 'number'
    || typeof value.zIndex !== 'number'
    || typeof value.hidden !== 'boolean') return null

  let binding: CommandBinding | undefined
  if (value.binding !== undefined) {
    if (!isRecord(value.binding)
      || !hasOnlyFields(value.binding, BINDING_FIELDS)
      || !BINDING_KINDS.has(value.binding.kind as string)
      || !isNonEmptyString(value.binding.id)) return null
    binding = { kind: value.binding.kind as CommandBindingKind, id: value.binding.id }
  }

  return {
    id: value.id,
    kind: value.kind,
    definitionId: value.definitionId,
    ...(binding ? { binding } : {}),
    parentId: value.parentId,
    x: value.x,
    y: value.y,
    width: value.width,
    height: value.height,
    zIndex: value.zIndex,
    hidden: value.hidden,
  }
}

const requiredInstanceKey = (item: LayoutItem): string => (
  canonicalBindingKey(item) ?? `${item.definitionId}:static`
)

export const validateInterfaceDocument = (input: unknown, knownIds: RegistryIds): ValidationResult => {
  if (isRecord(input) && 'version' in input && input.version !== INTERFACE_VERSION) {
    return failure('Неподдерживаемая версия интерфейса')
  }
  if (!isRecord(input)
    || !hasOnlyFields(input, DOCUMENT_FIELDS)
    || !('version' in input)
    || !('themeId' in input)
    || !('screens' in input)) {
    return failure('Некорректная структура файла интерфейса')
  }
  if (typeof input.themeId !== 'string' || !knownIds.themes.has(input.themeId as ThemeId)) {
    return failure('Неизвестная тема интерфейса')
  }
  if (!isRecord(input.screens)) return failure('Некорректная структура файла интерфейса')

  for (const screenId of Object.keys(input.screens)) {
    if (!knownIds.screens.has(screenId)) return failure('Неизвестный экран интерфейса')
  }

  const itemIds = new Set<string>()
  for (const [screenId, screen] of Object.entries(input.screens)) {
    if (!isRecord(screen)
      || !hasOnlyFields(screen, SCREEN_FIELDS)
      || screen.columns !== GRID_COLUMNS
      || screen.rows !== GRID_ROWS
      || !Array.isArray(screen.items)) {
      return failure('Некорректная структура файла интерфейса')
    }

    const commandInstances = new Set<string>()
    const items: LayoutItem[] = []
    for (const rawItem of screen.items) {
      if (isRecord(rawItem) && isRecord(rawItem.binding)
        && (!BINDING_KINDS.has(rawItem.binding.kind as string) || !isNonEmptyString(rawItem.binding.id))) {
        return failure('Неизвестная привязка кнопки')
      }
      const item = parseItem(rawItem)
      if (!item) return failure('Некорректная структура файла интерфейса')
      if (itemIds.has(item.id)) return failure('Повторяющийся идентификатор элемента')
      itemIds.add(item.id)
      const registry = item.kind === 'panel' ? knownIds.panels : knownIds.commands
      if (!registry.has(item.definitionId)) return failure('Неизвестная панель или кнопка')
      if (!hasValidGeometry(item, knownIds)) return failure('Некорректные координаты или размеры')
      if (!validateBinding(item, knownIds)) return failure('Неизвестная привязка кнопки')
      if (item.kind === 'command') {
        const instanceKey = requiredInstanceKey(item)
        if (commandInstances.has(instanceKey)) return failure('Повторяющийся идентификатор элемента')
        commandInstances.add(instanceKey)
      }
      items.push(item)
    }

    const byId = new Map(items.map((item) => [item.id, item]))
    for (const item of items) {
      if (item.parentId === null) continue
      const parent = byId.get(item.parentId)
      if (item.kind !== 'command'
        || !parent
        || parent.kind !== 'panel'
        || !(knownIds.commandPanels[item.definitionId] ?? []).includes(parent.definitionId)) {
        return failure('Некорректная родительская панель')
      }
      if (item.x < parent.x
        || item.y < parent.y
        || item.x + item.width > parent.x + parent.width
        || item.y + item.height > parent.y + parent.height) {
        return failure('Некорректные координаты или размеры')
      }
    }

    const visibleItems = items.filter((item) => !item.hidden)
    for (let index = 0; index < visibleItems.length; index += 1) {
      const item = visibleItems[index]
      for (const sibling of visibleItems.slice(index + 1)) {
        if (item.parentId === sibling.parentId
          && !canShareRuntimeSpace(screenId, item, sibling)
          && item.x < sibling.x + sibling.width
          && item.x + item.width > sibling.x
          && item.y < sibling.y + sibling.height
          && item.y + item.height > sibling.y) {
          return failure('Некорректные координаты или размеры')
        }
      }
    }
  }

  const requiredDocument = knownIds.requiredDocument ?? createDefaultInterfaceDocument()
  for (const [screenId, requiredScreen] of Object.entries(requiredDocument.screens)) {
    const importedScreen = (input.screens as Record<string, ScreenLayout>)[screenId]
    const actualInstances = new Set(
      (importedScreen?.items ?? [])
        .filter((item) => item.kind === 'command')
        .map(requiredInstanceKey),
    )
    for (const required of requiredScreen.items) {
      if (required.kind === 'command' && !actualInstances.has(requiredInstanceKey(required))) {
        return failure('Отсутствует обязательная команда')
      }
    }
  }

  return { success: true, document: input as unknown as InterfaceDocumentV1 }
}
