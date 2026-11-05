import { useEffect, useId, useMemo, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { Cpu, PackageOpen, Wrench } from 'lucide-react'
import type { Dispatch, EquipmentModule, GameState } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'

type SlotDefinition = {
  id: string
  type: EquipmentModule['slot']
  label: string
  description: string
}

const slots: SlotDefinition[] = [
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
  const [selectedSlotId, setSelectedSlotId] = useState('weapon-1')
  const [selectedModuleId, setSelectedModuleId] = useState<string | null>(null)
  const selectedSlot = slots.find((slot) => slot.id === selectedSlotId) ?? slots[0]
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
        if (selected) dispatch({ type: 'module/install', moduleId: selected.id, slotId: selectedSlot.id })
      },
      getLoadoutSelection: () => ({
        slotId: selectedSlot.id,
        moduleId: selected?.id ?? null,
        unavailableReason: selected ? null : 'В трюме нет совместимых модулей для выбранного слота',
        compatibleModuleIds: cargoGroups.map(({ module }) => module.id),
      }),
    })
  }, [cargoGroups, dispatch, registerLocal, selected, selectedSlot.id])

  return (
    <div className="loadout-layout">
      <aside className="loadout-slots">
        <span className="eyebrow">Корабль «Заводной»</span>
        <h1>Комплектация</h1>
        <p>Выберите слот, затем совместимый модуль из трюма.</p>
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
                <span><strong>{slot.label}</strong><small>{module?.name ?? 'Пустой слот'}</small></span>
              </button>
            )
          })}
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
          <span className="eyebrow">Выбранный слот</span>
          <h2>{selectedSlot.label}</h2>
          <p>{selectedSlot.description}</p>
          <div className="installed-module-card">
            <span className="installed-module-icon"><Wrench size={26} /></span>
            <span className="eyebrow">Установлено</span>
            <h3>{installed?.name ?? 'Пустой слот'}</h3>
            {installed ? (
              <>
                <span>Состояние {installed.condition}%</span>
                <dl>
                  {Object.entries(installed.stats).map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
                </dl>
              </>
            ) : <span>Слот готов к установке</span>}
          </div>
          {selectedSlot.type === 'scanner' && <p className="scanner-power">Мощность сканера: <strong>{state.scannerPower}</strong></p>}
          {selectedSlot.type === 'engine' && <p className="scanner-power">Скорость корабля: <strong>{state.shipSpeed} км/с</strong></p>}
        </section>

        <section className="loadout-cargo" aria-label="Совместимые модули в трюме">
          <div className="equipment-section-heading">
            <div><span className="eyebrow">Ручная установка</span><h2>Трюм · {selectedSlot.label}</h2></div>
            <PackageOpen size={20} />
          </div>
          {!externalCommands && <div className="cargo-module-list">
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
          {!selected && <p className="command-reason" role="alert">В трюме нет совместимых модулей для выбранного слота</p>}
          {selected && (
            <div className="loadout-selection">
              <span className="eyebrow">Будет установлен</span>
              <strong>{selected.name}</strong>
              {installed && <small>{installed.name} вернётся в трюм</small>}
            </div>
          )}
          <button
            type="button"
            className="primary-button"
            hidden={externalCommands}
            disabled={!selected}
            onClick={() => selected && dispatch({ type: 'module/install', moduleId: selected.id, slotId: selectedSlot.id })}
          >
            <Wrench size={17} />Установить
          </button>
        </section>
      </div>
    </div>
  )
}
