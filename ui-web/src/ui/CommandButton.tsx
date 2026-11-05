import type { KeyboardEvent } from 'react'
import type { CommandContext, CommandDefinition } from './commands'
import type { LayoutItem } from './schema'

export interface CommandButtonProps {
  definition: CommandDefinition
  item: LayoutItem
  context: CommandContext
  editing: boolean
  onSelect: (itemId: string) => void
}

export function CommandButton({ definition, item, context, editing, onSelect }: CommandButtonProps) {
  const enabled = definition.isEnabled(context, item.binding)
  const reason = definition.unavailableReason(context, item.binding)
  const label = definition.labelFor?.(context, item.binding) ?? definition.label
  const inScene = item.parentId === 'space-context-actions' || item.parentId === 'space-context-weapon'
  const primary = definition.id === 'space.land' || definition.id === 'space.jump' || definition.id === 'space.routeConfirm'
  const isTab = definition.id === 'planet.mode' || definition.id === 'equipment.selectCategory'
    || definition.id === 'market.selectCategory' || definition.id === 'loadout.selectSlot'
  const selected = definition.id === 'planet.mode'
    ? context.state.planetMode === item.binding?.id
    : definition.id === 'equipment.selectCategory'
      ? context.local.getEquipmentSelection?.()?.category === item.binding?.id
      : definition.id === 'market.selectCategory'
        ? context.local.getMarketSelection?.()?.category === item.binding?.id
        : definition.id === 'loadout.selectSlot'
          ? context.local.getLoadoutSelection?.()?.slotId === item.binding?.id
          : definition.id === 'equipment.selectModule'
            ? context.local.getEquipmentSelection?.()?.moduleId === item.binding?.id
            : definition.id === 'loadout.selectModule'
              ? context.local.getLoadoutSelection?.()?.moduleId === item.binding?.id
              : definition.id === 'market.selectCommodity'
                ? context.local.getMarketSelection?.()?.commodityId === item.binding?.id
                : definition.id === 'market.selectSide'
                  ? context.local.getMarketSelection?.()?.side === item.binding?.id
                  : definition.id === 'space.weaponSlot'
                    ? context.activeSlot === Number(item.binding?.id)
                    : undefined
  const navigateTabs = (event: KeyboardEvent<HTMLButtonElement>) => {
    if (!isTab || editing || !['ArrowRight', 'ArrowDown', 'ArrowLeft', 'ArrowUp', 'Home', 'End'].includes(event.key)) return
    const grid = event.currentTarget.closest('.react-grid-layout')
    const tabs = Array.from(grid?.querySelectorAll<HTMLButtonElement>(`[role="tab"][data-command-id="${definition.id}"]`) ?? [])
      .filter((tab) => !tab.disabled)
    const currentIndex = tabs.indexOf(event.currentTarget)
    if (currentIndex < 0 || !tabs.length) return
    event.preventDefault()
    const nextIndex = event.key === 'Home'
      ? 0
      : event.key === 'End'
        ? tabs.length - 1
        : (currentIndex + (event.key === 'ArrowRight' || event.key === 'ArrowDown' ? 1 : -1) + tabs.length) % tabs.length
    const next = tabs[nextIndex]
    next.focus()
    next.click()
  }
  return (
    <button
      type="button"
      id={definition.id === 'planet.mode' ? `planet-tab-${item.binding?.id}` : undefined}
      role={isTab ? 'tab' : undefined}
      className={inScene ? `${primary ? 'primary-button' : 'action-button'}${definition.id === 'space.weapons' ? ` weapon-toggle${context.weaponsOpen ? ' active' : ''}` : ''}` : undefined}
      data-command-id={definition.id}
      data-binding-id={item.binding?.id}
      aria-label={label}
      aria-description={definition.description}
      aria-keyshortcuts={definition.hotkey}
      aria-selected={isTab ? selected : undefined}
      aria-pressed={!isTab ? selected : undefined}
      aria-expanded={definition.id === 'space.weapons' ? context.weaponsOpen : undefined}
      aria-controls={definition.id === 'space.weapons' ? 'weapon-rail' : definition.id === 'planet.mode' ? 'planet-mode-panel' : undefined}
      tabIndex={isTab ? selected ? 0 : -1 : undefined}
      onKeyDown={navigateTabs}
      style={{ pointerEvents: 'auto' }}
      disabled={!editing && !enabled}
      aria-describedby={!editing && !enabled && reason ? `${item.id}-reason` : undefined}
      onClick={() => editing ? onSelect(item.id) : definition.execute(context, item.binding)}
    >
      {definition.icon}<span>{label}</span>
      {!editing && !enabled && reason && <span id={`${item.id}-reason`} className="sr-only">{reason}</span>}
    </button>
  )
}
