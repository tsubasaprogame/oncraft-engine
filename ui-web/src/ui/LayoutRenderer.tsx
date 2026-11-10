import { useCallback, useMemo, useState } from 'react'
import type { MouseEvent as ReactMouseEvent, ReactNode, Ref } from 'react'
import ReactGridLayout from 'react-grid-layout'
import type { Layout as RglLayout, LayoutItem as RglItem, ResizeHandleAxis } from 'react-grid-layout'
import type { Compactor } from 'react-grid-layout/core'
import 'react-grid-layout/css/styles.css'
import 'react-resizable/css/styles.css'
import { targetInSystem } from '../data/demo'
import { CommandButton } from './CommandButton'
import { commandRegistry } from './commands'
import type { CommandContext, CommandLocalHandlers } from './commands'
import { resolveRglCollisions } from './geometry'
import { getRegisteredMinimumSize } from './registryConstraints'
import { useInterface } from './InterfaceContext'
import { panelRegistry } from './panels'
import type { PanelContext } from './panels'
import { createDefaultInterfaceDocument, GRID_COLUMNS, GRID_ROWS } from './schema'
import type { LayoutItem, ScreenLayout } from './schema'
import { GRID_MARGIN, useWorkspaceSize } from './useWorkspaceSize'

export interface LayoutRendererProps {
  screenId: string
  workspace: 'hud' | 'overlay'
  context: PanelContext
}

interface RendererShared {
  screenId: string
  screen: ScreenLayout
  context: PanelContext
  editing: boolean
  workspaceWidth: number
  rowHeight: number
  rootRef: React.RefObject<HTMLDivElement | null>
  localRegistry: Readonly<Record<string, CommandLocalHandlers>>
  registerLocal: (panelId: string, handlers: CommandLocalHandlers) => void
}

const dragConfig = (editing: boolean, parentId: string | null) => ({
  enabled: editing,
  bounded: true,
  handle: parentId === null ? '.layout-drag-handle-root' : '.layout-drag-handle-nested',
  cancel: 'button, input, select, textarea',
})

const resizeConfig = (editing: boolean) => ({
  enabled: editing,
  handles: ['se'] as const,
  handleComponent: (axis: ResizeHandleAxis, ref: Ref<HTMLElement>) => (
    <span
      ref={ref}
      className={`react-resizable-handle react-resizable-handle-${axis}`}
      data-layout-resize-handle={axis}
      aria-hidden="true"
    />
  ),
})

const isRuntimeVisible = (item: LayoutItem, shared: RendererShared): boolean => {
  if (item.hidden) return false
  const live = shared.context.state.runtime === 'live'
  const local = item.parentId ? shared.localRegistry[item.parentId] ?? {} : shared.context.local
  if (item.kind === 'command') {
    if (live && [
      'space.map', 'space.communication', 'space.scan', 'space.prices',
      'planet.facility', 'planet.primary', 'planet.diagnostics', 'planet.dialogue', 'planet.archive', 'planet.cityRoute',
      'equipment.selectCategory', 'equipment.selectModule', 'equipment.buy',
      'loadout.selectSlot', 'loadout.selectModule', 'loadout.install',
      'market.selectCategory', 'market.selectCommodity', 'market.selectSide', 'market.quantity', 'market.quantitySlider', 'market.max', 'market.confirm',
    ].includes(item.definitionId)) return false
    if (live && item.definitionId === 'space.weaponSlot') {
      return shared.context.state.weapons.some((weapon) => String(weapon.slotIndex) === item.binding?.id)
    }
    if (item.definitionId === 'equipment.selectModule') {
      const visible = local.getEquipmentSelection?.()?.visibleModuleIds
      if (visible && item.binding && !visible.includes(item.binding.id)) return false
    }
    if (item.definitionId === 'loadout.selectModule') {
      const compatible = local.getLoadoutSelection?.()?.compatibleModuleIds
      if (compatible && item.binding && !compatible.includes(item.binding.id)) return false
    }
    if (item.definitionId === 'market.selectCommodity' && item.binding) {
      const category = local.getMarketCategory?.()
      const commodity = shared.context.state.commodities.find(({ id }) => id === item.binding?.id)
      if (category && category !== 'all' && commodity?.category !== category) return false
    }
    if (item.parentId === 'planet-screen' && ['planet.facility', 'planet.primary', 'planet.diagnostics', 'planet.dialogue', 'planet.archive', 'planet.cityRoute'].includes(item.definitionId)) {
      if (shared.context.state.planetMode !== 'port') return false
      const facility = local.getPlanetSelection?.()?.facility
      if (item.definitionId === 'planet.diagnostics' && facility && facility !== 'spaceport') return false
      if (item.definitionId === 'planet.archive' && facility && facility !== 'archive') return false
    }
  }
  if (item.kind === 'panel' && item.definitionId === 'space.weapons') return shared.context.weaponsOpen
  if (shared.screenId === 'space' && (
    item.definitionId === 'space.context'
    || item.definitionId === 'space.weaponToggle'
    || item.definitionId === 'space.weapons'
    || item.parentId === 'space-context-actions'
    || item.parentId === 'space-context-weapon'
  )) {
    if (item.definitionId === 'space.weaponToggle' || item.definitionId === 'space.weapons') return true
    const target = targetInSystem(shared.context.state.systemId, shared.context.state.selectedTargetId, shared.context.state.targets)
    if (item.kind === 'panel') return item.definitionId !== 'space.context' || Boolean(target)
    if (!target) return false
    const route = shared.context.state.route
    const isActiveRoute = route?.targetId === target.id
    const hasArrived = Boolean(isActiveRoute && route?.daysRemaining === 0)
    const isPilot = target.targetType === 'ship' && (shared.context.state.targetHull[target.id] ?? target.maxHull) > 0
    if (item.definitionId === 'space.communication' || item.definitionId === 'space.scan') return isPilot
    if (item.definitionId === 'space.prices') return target.targetType === 'planet' || target.targetType === 'station'
    if (item.definitionId === 'space.land') return live
      ? Boolean(target.canLand) || shared.context.state.pendingLandingTargetId === target.id
      : target.targetType === 'planet' && hasArrived
    if (item.definitionId === 'space.jump') return live
      ? Boolean(target.canJump)
      : target.targetType === 'jump' && hasArrived && Boolean(route?.awaitingJump)
    if (item.definitionId === 'space.routeConfirm' || item.definitionId === 'space.routeCancel') {
      const selection = shared.localRegistry[item.parentId ?? '']?.getSpaceContextSelection?.()
      return Boolean(selection?.confirmingRoute && route && !isActiveRoute)
    }
    return item.definitionId === 'space.route'
  }
  if (shared.screenId !== 'planet' || item.kind !== 'panel') return true
  const modeByPanel: Readonly<Record<string, PanelContext['state']['planetMode']>> = {
    'equipment.shop': 'equipment',
    'loadout.ship': 'ship',
    'market.commodities': 'market',
  }
  const mode = modeByPanel[item.definitionId]
  return mode ? shared.context.state.planetMode === mode : true
}

const makePushCompactor = (items: LayoutItem[], parentId: string | null, screenId: string): Compactor => {
  const parent = parentId ? items.find((item) => item.id === parentId) ?? null : null
  const originX = parent?.x ?? 0
  const originY = parent?.y ?? 0
  return {
    type: null,
    allowOverlap: false,
    compact: (layout) => {
      const resolved = resolveRglCollisions(layout, items, parentId, screenId)
      const byId = new Map(resolved.map((item) => [item.id, item]))
      return layout.map((geometry) => {
        const item = byId.get(geometry.i)
        return item ? {
          ...geometry,
          x: item.x - originX,
          y: item.y - originY,
          w: item.width,
          h: item.height,
        } : geometry
      })
    },
  }
}

const geometryFor = (item: LayoutItem, parent: LayoutItem | null, editing: boolean): RglItem => {
  const minimum = getRegisteredMinimumSize(item.kind, item.definitionId)
  return {
    i: item.id,
    x: item.x - (parent?.x ?? 0),
    y: item.y - (parent?.y ?? 0),
    w: item.width,
    h: item.height,
    minW: minimum.minWidth,
    minH: minimum.minHeight,
    static: !editing,
  }
}

const pointerCoordinates = (event: Event): { clientX: number; clientY: number } | null => {
  if (!('clientX' in event) || !('clientY' in event)) return null
  const { clientX, clientY } = event as MouseEvent
  return Number.isFinite(clientX) && Number.isFinite(clientY)
    ? { clientX, clientY }
    : null
}

function PanelContent({ item, shared }: { item: LayoutItem; shared: RendererShared }) {
  const definition = panelRegistry[item.definitionId]
  const register = shared.registerLocal
  const registerLocal = useCallback((handlers: CommandLocalHandlers) => {
    register(item.id, handlers)
  }, [item.id, register])
  if (!definition) return null
  const context: PanelContext = {
    ...shared.context,
    local: shared.localRegistry[item.id] ?? {},
    registerLocal,
  }
  return <div style={{ display: 'contents', pointerEvents: 'auto' }}>{definition.render(context)}</div>
}

function MarketQuantity({ item, context, editing, onSelect }: {
  item: LayoutItem
  context: CommandContext
  editing: boolean
  onSelect: (itemId: string) => void
}) {
  const isSlider = item.definitionId === 'market.quantitySlider'
  const definition = commandRegistry[isSlider ? 'market.quantitySlider' : 'market.quantity']
  const selection = context.local.getMarketSelection?.() ?? null
  const enabled = definition.isEnabled(context, item.binding)
  const reason = definition.unavailableReason(context, item.binding)
  const disabled = !editing && (!enabled || !selection)
  return (
    <>
      <input
        type={isSlider ? 'range' : 'number'}
        data-command-id={definition.id}
        aria-label={isSlider ? 'Количество ползунком' : 'Количество'}
        aria-description={definition.description}
        aria-describedby={!editing && !enabled && reason ? `${item.id}-reason` : undefined}
        min={selection?.maxQuantity === 0 ? 0 : 1}
        max={selection?.maxQuantity ?? 0}
        value={selection?.quantity ?? 0}
        disabled={disabled}
        readOnly={editing}
        onClick={() => { if (editing) onSelect(item.id) }}
        onChange={(event) => {
          if (!editing) context.local.setQuantity?.(Number(event.target.value))
        }}
      />
      {!editing && !enabled && reason && <span id={`${item.id}-reason`} className="sr-only">{reason}</span>}
    </>
  )
}

function CommandControl({ item, context, editing, onSelect }: {
  item: LayoutItem
  context: CommandContext
  editing: boolean
  onSelect: (itemId: string) => void
}) {
  if (item.definitionId === 'market.quantity' || item.definitionId === 'market.quantitySlider') {
    return <MarketQuantity item={item} context={context} editing={editing} onSelect={onSelect} />
  }
  const baseDefinition = commandRegistry[item.definitionId as keyof typeof commandRegistry]
  if (!baseDefinition) return null
  const selection = item.definitionId === 'market.confirm' ? context.local.getMarketSelection?.() : null
  const definition = selection ? {
    ...baseDefinition,
    label: selection.side === 'buy' ? 'Подтвердить покупку' : 'Подтвердить продажу',
  } : baseDefinition
  return <CommandButton definition={definition} item={item} context={context} editing={editing} onSelect={onSelect} />
}

function ScopedGrid({ parentId, shared }: { parentId: string | null; shared: RendererShared }) {
  const { dispatch, selectItem } = useInterface()
  const parent = parentId ? shared.screen.items.find((item) => item.id === parentId) ?? null : null
  const scopedItems = shared.screen.items.filter((item) => (
    item.parentId === parentId && isRuntimeVisible(item, shared)
  ))
  const compactor = useMemo(
    () => makePushCompactor(shared.screen.items, parentId, shared.screenId),
    [parentId, shared.screen.items, shared.screenId],
  )
  const layout = useMemo(
    () => scopedItems.map((item) => geometryFor(item, parent, shared.editing)),
    [parent, scopedItems, shared.editing],
  )
  const cols = parent?.width ?? GRID_COLUMNS
  const maxRows = parent?.height ?? GRID_ROWS
  const width = parent ? shared.workspaceWidth * parent.width / GRID_COLUMNS : shared.workspaceWidth

  const absoluteDropPosition = (event: Event, fallback: { x: number; y: number }) => {
    const pointer = pointerCoordinates(event)
    const bounds = shared.rootRef.current?.getBoundingClientRect()
    if (!pointer || !bounds || bounds.width === 0 || bounds.height === 0) return fallback
    return {
      x: Math.floor((pointer.clientX - bounds.left) / ((shared.workspaceWidth + GRID_MARGIN) / GRID_COLUMNS)),
      y: Math.floor((pointer.clientY - bounds.top) / (shared.rowHeight + GRID_MARGIN)),
    }
  }

  const compatibleDropPanel = (item: LayoutItem, absolute: { x: number; y: number }, event: Event): LayoutItem | null => {
    const definition = commandRegistry[item.definitionId as keyof typeof commandRegistry]
    if (!definition) return null
    const panels = shared.screen.items.filter((candidate) => (
      candidate.kind === 'panel'
      && isRuntimeVisible(candidate, shared)
      && definition.compatiblePanels.includes(candidate.definitionId)
    ))
    const pointer = pointerCoordinates(event)
    if (pointer) {
      for (const panel of panels) {
        const element = shared.rootRef.current?.querySelector(`[data-item-id="${panel.id}"]`)
        const bounds = element?.getBoundingClientRect()
        if (bounds && bounds.width > 0 && bounds.height > 0
          && pointer.clientX >= bounds.left && pointer.clientX <= bounds.right
          && pointer.clientY >= bounds.top && pointer.clientY <= bounds.bottom) return panel
      }
      return null
    }
    const centerX = absolute.x + item.width / 2
    const centerY = absolute.y + item.height / 2
    return panels.find((panel) => (
      centerX >= panel.x && centerX < panel.x + panel.width
      && centerY >= panel.y && centerY < panel.y + panel.height
    )) ?? null
  }

  const stopNestedEvent = (event: Event) => {
    if (parentId !== null) event.stopPropagation()
  }

  const onDragStop = (_layout: RglLayout, _old: RglItem | null, next: RglItem | null, _placeholder: RglItem | null, event: Event) => {
    stopNestedEvent(event)
    if (!next) return
    const item = shared.screen.items.find((candidate) => candidate.id === next.i)
    if (!item) return
    const absolute = { x: (parent?.x ?? 0) + next.x, y: (parent?.y ?? 0) + next.y }
    if (item.kind === 'panel') {
      dispatch({ type: 'item/move', screenId: shared.screenId, itemId: item.id, ...absolute })
      return
    }
    const target = compatibleDropPanel(item, absolute, event)
    if (target && target.id !== item.parentId) {
      dispatch({
        type: 'item/reparent',
        screenId: shared.screenId,
        itemId: item.id,
        parentId: target.id,
        ...absoluteDropPosition(event, absolute),
      })
    } else if (item.parentId !== null && !target) {
      dispatch({
        type: 'item/reparent',
        screenId: shared.screenId,
        itemId: item.id,
        parentId: null,
        ...absoluteDropPosition(event, absolute),
      })
    } else {
      dispatch({ type: 'item/move', screenId: shared.screenId, itemId: item.id, ...absolute })
    }
  }

  const onResizeStop = (_layout: RglLayout, _old: RglItem | null, next: RglItem | null, _placeholder: RglItem | null, event: Event) => {
    stopNestedEvent(event)
    if (!next) return
    dispatch({ type: 'item/resize', screenId: shared.screenId, itemId: next.i, width: next.w, height: next.h })
  }

  const stopPropagation = (event: ReactMouseEvent) => {
    if (parentId !== null) event.stopPropagation()
  }

  return (
    <ReactGridLayout
      width={Math.max(1, width)}
      layout={layout}
      compactor={compactor}
      gridConfig={{ cols, rowHeight: shared.rowHeight, margin: [GRID_MARGIN, GRID_MARGIN], containerPadding: [0, 0], maxRows }}
      dragConfig={dragConfig(shared.editing, parentId)}
      resizeConfig={resizeConfig(shared.editing)}
      autoSize={false}
      style={{ height: '100%', pointerEvents: 'none' }}
      onDragStop={onDragStop}
      onResizeStop={onResizeStop}
    >
      {scopedItems.map((item) => {
        const local = parentId ? shared.localRegistry[parentId] ?? {} : shared.context.local
        const context = { ...shared.context, local }
        return (
          <div
            key={item.id}
            data-item-id={item.id}
            data-kind={item.kind}
            data-parent-id={parentId ?? ''}
            className={item.kind === 'panel' ? 'layout-panel' : 'layout-command'}
            style={{
              position: 'relative',
              overflow: 'visible',
              pointerEvents: item.kind === 'panel' && shared.screenId === 'space' && !shared.editing ? 'none' : 'auto',
              zIndex: item.zIndex + (parentId === null ? 4 : 0),
            }}
            onMouseDown={stopPropagation}
            onClick={(event) => {
              if (parentId !== null) event.stopPropagation()
              if (shared.editing && item.kind === 'panel') selectItem(item.id)
            }}
          >
            {shared.editing && <span className={`layout-drag-handle ${parentId === null ? 'layout-drag-handle-root' : 'layout-drag-handle-nested'}`} aria-hidden="true" style={{ position: 'absolute', zIndex: 20, top: 0, right: 0, width: 18, height: 18, cursor: 'move' }} />}
            {item.kind === 'panel' ? (
              <>
                <div style={{ position: 'absolute', inset: 0, overflow: 'auto' }}>
                  <PanelContent item={item} shared={shared} />
                </div>
                {/*
                  Дочерние элементы панели живут в отдельном слое. Раньше слой
                  был пустой по высоте (`inset: 0` внутри ячейки без размера),
                  поэтому вложенная сетка видела контейнер нулевой высоты и
                  не показывала ничего: команды панели исчезали вместе с ней.
                */}
                <div
                  data-testid={`layout-${shared.screenId}-panel-${item.id}`}
                  data-parent-id={item.id}
                  style={{ position: 'absolute', inset: 0, zIndex: 16, pointerEvents: 'none' }}
                >
                  <ScopedGrid parentId={item.id} shared={shared} />
                </div>
              </>
            ) : (
              <CommandControl item={item} context={context} editing={shared.editing} onSelect={selectItem} />
            )}
          </div>
        )
      })}
    </ReactGridLayout>
  )
}

export function LayoutRenderer({ screenId, workspace, context }: LayoutRendererProps): ReactNode {
  const { state, editing } = useInterface()
  const { containerRef, width, rowHeight, mounted } = useWorkspaceSize()
  const [localRegistry, setLocalRegistry] = useState<Record<string, CommandLocalHandlers>>({})
  const screen = state.present.screens[screenId]
  const defaultItems = useMemo(
    () => createDefaultInterfaceDocument().screens[screenId]?.items ?? [],
    [screenId],
  )
  const registerLocal = useCallback((panelId: string, handlers: CommandLocalHandlers) => {
    setLocalRegistry((current) => current[panelId] === handlers ? current : { ...current, [panelId]: handlers })
  }, [])

  if (!screen) return null
  const shared: RendererShared = {
    screenId,
    screen,
    context,
    editing,
    workspaceWidth: width,
    rowHeight,
    rootRef: containerRef,
    localRegistry,
    registerLocal,
  }

  return (
    <div
      ref={containerRef}
      data-testid={`layout-${screenId}`}
      data-screen-id={screenId}
      data-workspace={workspace}
      data-parent-id=""
      data-columns={screen.columns}
      data-rows={screen.rows}
      data-hidden-count={screen.items.filter((item) => {
        const defaultItem = defaultItems.find((candidate) => candidate.id === item.id)
        return item.hidden && !defaultItem?.hidden
      }).length}
      data-layout={JSON.stringify(screen)}
      style={{
        position: 'relative',
        width: '100%',
        height: workspace === 'overlay' ? '65vh' : '100%',
        maxHeight: workspace === 'overlay' ? 680 : undefined,
        minHeight: workspace === 'overlay' ? 320 : 0,
        pointerEvents: 'none',
      }}
    >
      {mounted && <ScopedGrid parentId={null} shared={shared} />}
    </div>
  )
}
