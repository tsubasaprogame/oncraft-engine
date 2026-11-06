import { useEffect, useId, useMemo, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { Cpu, PackageOpen, Wrench } from 'lucide-react'
import type { Dispatch, EquipmentModule, GameState } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'
import { CargoInventory } from './InventoryPanel'
import { ShipBlueprint } from './ShipBlueprint'

type SlotDefinition = {
  id: string
  type: EquipmentModule['slot']
  label: string
  description: string
}

const demoSlots: SlotDefinition[] = [
  { id: 'weapon-1', type: 'weapon', label: 'Оружие 1', description: 'Основной оружейный контур' },
  { id: 'weapon-2', type: 'weapon', label: 'Оружие 2', description: 'Второй оружейный контур' },
  { id: 'weapon-3', type: 'weapon', label: 'Оружие 3', description: 'Третий оружейный контур' },
  { id: 'weapon-4', type: 'weapon', label: 'Оружие 4', description: 'Четвёртый оружейный контур' },
  { id: 'weapon-5', type: 'weapon', label: 'Оружие 5', description: 'Резервный оружейный контур' },
  { id: 'scanner', type: 'scanner', label: 'Сканер', description: 'Обзор и анализ целей' },
  { id: 'engine', type: 'engine', label: 'Двигатель', description: 'Манёвровая установка' },
]

interface ShipLoadoutProps {
  state: GameState
  dispatch: Dispatch
  registerLocal?: (handlers: CommandLocalHandlers) => void
  externalCommands?: boolean
}

export function ShipLoadout({ state, dispatch, registerLocal, externalCommands = false }: ShipLoadoutProps) {
  const baseId = useId()
  const live = state.runtime === 'live'
  const slots = useMemo<SlotDefinition[]>(() => {
    if (!live) return demoSlots
    return Object.keys(state.installedModules).sort((a, b) => a.localeCompare(b, undefined, { numeric: true })).map((id) => {
      const installedId = state.installedModules[id]
      const module = state.modules.find((candidate) => candidate.id === installedId)
      return {
        id,
        type: module?.slot ?? 'weapon',
        label: `Слот ${module?.slotIndex ?? id.replace('slot-', '')}`,
        description: module ? `${module.slot} · данные игрового мира` : 'Позиция оснащения корабля',
      }
    })
  }, [live, state.installedModules, state.modules])
  const [selectedSlotId, setSelectedSlotId] = useState('weapon-1')
  const [selectedModuleId, setSelectedModuleId] = useState<string | null>(null)
  const selectedSlot = slots.find((slot) => slot.id === selectedSlotId) ?? slots[0] ?? demoSlots[0]
  const installed = state.modules.find((module) => module.id === state.installedModules[selectedSlot.id]) ?? null
  const cargoGroups = useMemo(() => {
    const compatibleCargo = state.cargoModules
      .map((id) => state.modules.find((module) => module.id === id))
      .filter((module): module is EquipmentModule => Boolean(module && module.slot === selectedSlot.type))
    return compatibleCargo.reduce<{ module: EquipmentModule; quantity: number }[]>((groups, module) => {
      const existing = groups.find((group) => group.module.id === module.id)
      if (existing) existing.quantity += 1
      else groups.push({ module, quantity: 1 })
      return groups
    }, [])
  }, [selectedSlot.type, state.cargoModules, state.modules])
  const selected = cargoGroups.find((group) => group.module.id === selectedModuleId)?.module ?? cargoGroups[0]?.module ?? null
  const panelId = `${baseId}-slot-panel`

  const navigateSlot = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    let nextIndex: number | null = null
    if (event.key === 'ArrowRight' || event.key === 'ArrowDown') nextIndex = (index + 1) % slots.length
    if (event.key === 'ArrowLeft' || event.key === 'ArrowUp') nextIndex = (index - 1 + slots.length) % slots.length
    if (event.key === 'Home') nextIndex = 0
    if (event.key === 'End') nextIndex = slots.length - 1
    if (nextIndex === null) return
    event.preventDefault()
    const next = slots[nextIndex]
    setSelectedSlotId(next.id)
    document.getElementById(`${baseId}-tab-${next.id}`)?.focus()
  }

  useEffect(() => {
    registerLocal?.({
      selectSlot: setSelectedSlotId,
      selectModule: setSelectedModuleId,
      confirm: () => {
        if (!live && selected) dispatch({ type: 'module/install', moduleId: selected.id, slotId: selectedSlot.id })
      },
      getLoadoutSelection: () => ({
        slotId: selectedSlot.id,
        moduleId: live ? null : selected?.id ?? null,
        unavailableReason: live ? 'Установка модулей не поддержана render-api v1' : selected ? null : 'В трюме нет совместимых модулей для выбранного слота',
        compatibleModuleIds: live ? [] : cargoGroups.map(({ module }) => module.id),
      }),
    })
  }, [cargoGroups, dispatch, live, registerLocal, selected, selectedSlot.id])

  return (
    <div className="ship-command-layout" data-testid="ship-loadout" data-runtime={live ? 'live' : 'demo'}>
      <header className="ship-summary">
        <span>Корпус<b>{state.hull}%</b></span>
        <span>Броня корпуса<b>{state.damageReduction}%</b></span>
        <span>Скорость<b>{state.shipSpeed} км/с</b></span>
        <span>Оснащение<b>{slots.filter((slot) => state.installedModules[slot.id]).length} / {slots.length || '—'}</b></span>
      </header>

      <div className="loadout-layout">
        <aside className="loadout-slots">
          <span className="eyebrow">{live ? 'LIVE · игровой снимок' : 'Корабль игрока'}</span>
          <h1>{state.shipName ?? '«Заводной»'}</h1>
          <ShipBlueprint shipName={state.shipName ?? 'Заводной'} />
          <p>Выберите позицию, чтобы увидеть модуль и его характеристики.</p>
          {!externalCommands && <div className="loadout-slot-list" role="tablist" aria-label="Слоты корабля">
            {slots.map((slot, index) => {
              const module = state.modules.find((item) => item.id === state.installedModules[slot.id])
              return (
                <button
                  key={slot.id}
                  id={`${baseId}-tab-${slot.id}`}
                  type="button"
                  role="tab"
                  aria-label={slot.label}
                  aria-selected={selectedSlot.id === slot.id}
                  aria-controls={panelId}
                  tabIndex={selectedSlot.id === slot.id ? 0 : -1}
                  className={selectedSlot.id === slot.id ? 'active' : ''}
                  onClick={() => setSelectedSlotId(slot.id)}
                  onKeyDown={(event) => navigateSlot(event, index)}
                >
                  <Cpu size={18} />
                  <span><strong>{slot.label}</strong><small>{module?.name ?? 'Свободный слот для модуля'}</small></span>
                </button>
              )
            })}
          </div>}
          {externalCommands && <div className="loadout-slot-strip" aria-label="Позиции оснащения">
            {slots.map((slot) => <span key={slot.id} className={selectedSlot.id === slot.id ? 'active' : ''}>{slot.label}</span>)}
          </div>}
        </aside>

        <div
          id={panelId}
          className="loadout-panel"
          role="tabpanel"
          aria-label={externalCommands ? selectedSlot.label : undefined}
          aria-labelledby={externalCommands ? undefined : `${baseId}-tab-${selectedSlot.id}`}
        >
          <section className="loadout-installed" aria-label="Установленный модуль">
            <span className="eyebrow">Выбранная позиция</span>
            <h2>{selectedSlot.label}</h2>
            <p>{selectedSlot.description}</p>
            <div className="installed-module-card">
              <span className="installed-module-icon"><Wrench size={26} /></span>
              <span className="eyebrow">Установлено</span>
              <h3>{installed?.name ?? 'Свободный слот'}</h3>
              {installed ? (
                <>
                  <span>Состояние {installed.condition}%{installed.enabled === false ? ' · выключен' : ''}</span>
                  <dl>
                    {installed.energyAllocation !== undefined && <div><dt>Питание</dt><dd>{installed.energyAllocation}</dd></div>}
                    {Object.entries(installed.stats).map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
                  </dl>
                </>
              ) : <span>Позиция готова к установке совместимого модуля</span>}
            </div>
            {selectedSlot.type === 'scanner' && <p className="scanner-power">Мощность сканера: <strong>{state.scannerPower || '—'}</strong></p>}
            {selectedSlot.type === 'engine' && <p className="scanner-power">Скорость корабля: <strong>{state.shipSpeed} км/с</strong></p>}
            {live && <p className="command-hint">Режим чтения: установка и перераспределение питания не поддержаны render-api v1.</p>}
          </section>

          <section className="loadout-cargo" aria-label="Совместимые модули в трюме">
            <div className="equipment-section-heading">
              <div><span className="eyebrow">{live ? 'Позиция оснащения' : 'Ручная установка'}</span><h2>Трюм · {selectedSlot.label}</h2></div>
              <PackageOpen size={20} />
            </div>
            {!externalCommands && !live && <div className="cargo-module-list">
              {cargoGroups.map(({ module, quantity }) => (
                <button
                  key={module.id}
                  type="button"
                  className={`cargo-module ${selected?.id === module.id ? 'active' : ''}`}
                  aria-pressed={selected?.id === module.id}
                  onClick={() => setSelectedModuleId(module.id)}
                >
                  <span><strong>{module.name}</strong><small>Состояние {module.condition}% · {quantity} шт.</small></span>
                  <span>{Object.entries(module.stats).map(([label, value]) => `${label}: ${value}`).join(' · ')}</span>
                </button>
              ))}
            </div>}
            {!selected && !live && <p className="command-reason" role="alert">В трюме нет совместимых модулей для выбранного слота</p>}
            {selected && !live && (
              <div className="loadout-selection">
                <span className="eyebrow">Будет установлен</span>
                <strong>{selected.name}</strong>
                {installed && <small>{installed.name} вернётся в трюм</small>}
              </div>
            )}
            {live && <p className="command-hint">Игровой мир не передал отдельный список модулей в трюме.</p>}
            {!live && <button
              type="button"
              className="primary-button"
              hidden={externalCommands}
              disabled={!selected}
              onClick={() => selected && dispatch({ type: 'module/install', moduleId: selected.id, slotId: selectedSlot.id })}
            >
              <Wrench size={17} />Установить
            </button>}
          </section>
        </div>
      </div>
      <CargoInventory state={state} compact />
    </div>
  )
}
