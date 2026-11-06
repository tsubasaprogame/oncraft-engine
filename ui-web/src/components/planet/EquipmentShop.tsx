import { useEffect, useMemo, useState } from 'react'
import { ArrowRightLeft, Coins, PackageOpen, Ship } from 'lucide-react'
import type { Dispatch, EquipmentModule, GameState } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'
import { modulePurchaseError } from '../../state/equipment'
import { EquipmentModuleCard } from './EquipmentModuleCard'

type ShopFilter = 'all' | EquipmentModule['slot']

const slotLabels: Record<EquipmentModule['slot'], string> = {
  weapon: 'Оружие',
  scanner: 'Сканер',
  engine: 'Двигатель',
}

const filters: { id: ShopFilter; label: string }[] = [
  { id: 'all', label: 'Все модули' },
  { id: 'weapon', label: 'Оружие' },
  { id: 'scanner', label: 'Сканеры' },
  { id: 'engine', label: 'Двигатели' },
]

function installedSlotFor(module: EquipmentModule) {
  return module.slot === 'weapon' ? 'weapon-1' : module.slot
}

function signedDelta(value: number) {
  return value > 0 ? `+${value}` : `${value}`
}

interface EquipmentShopProps {
  state: GameState
  dispatch: Dispatch
  registerLocal?: (handlers: CommandLocalHandlers) => void
  externalCommands?: boolean
}

export function EquipmentShop({ state, dispatch, registerLocal, externalCommands = false }: EquipmentShopProps) {
  const [filter, setFilter] = useState<ShopFilter>('all')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [purchasePending, setPurchasePending] = useState(false)
  const changeFilter = (next: ShopFilter) => {
    setFilter(next)
    setSelectedId(null)
    setPurchasePending(false)
  }
  const saleCatalogue = useMemo(() => state.modules.filter((module) => module.price > 0), [state.modules])
  const visibleModules = useMemo(
    () => saleCatalogue.filter((module) => filter === 'all' || module.slot === filter),
    [filter, saleCatalogue],
  )
  const selected = saleCatalogue.find((module) => module.id === selectedId) ?? visibleModules[0] ?? null
  const installed = selected
    ? state.modules.find((module) => module.id === state.installedModules[installedSlotFor(selected)]) ?? null
    : null
  const statLabels = selected
    ? [...new Set([...Object.keys(selected.stats), ...Object.keys(installed?.stats ?? {})])]
    : []
  const unavailableReason = selected
    ? modulePurchaseError(state, selected.id)
    : 'В этой категории нет модулей для продажи'

  useEffect(() => {
    registerLocal?.({
      selectCategory: (next) => {
        if (filters.some(({ id }) => id === next)) changeFilter(next as ShopFilter)
      },
      selectModule: setSelectedId,
      confirm: () => {
        if (selected && !unavailableReason) setPurchasePending(true)
      },
      getEquipmentSelection: () => ({
        moduleId: selected?.id ?? null,
        unavailableReason,
        visibleModuleIds: visibleModules.map(({ id }) => id),
        category: filter,
      }),
    })
  }, [filter, registerLocal, selected, unavailableReason, visibleModules])

  useEffect(() => {
    if (!purchasePending) return
    const cancelOnEscape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return
      event.preventDefault()
      event.stopPropagation()
      setPurchasePending(false)
    }
    document.addEventListener('keydown', cancelOnEscape, true)
    return () => document.removeEventListener('keydown', cancelOnEscape, true)
  }, [purchasePending])

  return (
    <div className="equipment-layout">
      <aside className="equipment-filters" aria-label="Фильтры оборудования">
        <span className="eyebrow">Торговый ряд · ангар 04</span>
        <h1>Оборудование</h1>
        <p>Покупка помещает модуль в трюм. Установка выполняется отдельно на корабле.</p>
        {!externalCommands && <div className="equipment-filter-list">
          {filters.map((item) => (
            <button
              key={item.id}
              type="button"
              className={filter === item.id ? 'active' : ''}
              aria-label={item.label}
              aria-pressed={filter === item.id}
              onClick={() => changeFilter(item.id)}
            >
              {item.label}
              <span>{item.id === 'all' ? saleCatalogue.length : saleCatalogue.filter((module) => module.slot === item.id).length}</span>
            </button>
          ))}
        </div>}
        <div className="shop-cargo-note">
          <PackageOpen size={18} />
          <span><strong>Трюм: {state.cargoModules.length} мод.</strong><small>Без автоматической установки</small></span>
        </div>
        {!externalCommands && <button type="button" className="action-button" onClick={() => dispatch({ type: 'planet/mode', mode: 'ship' })}>
          <Ship size={17} />Корабль / трюм
        </button>}
      </aside>

      <section className="equipment-catalogue" aria-label="Каталог оборудования">
        <div className="equipment-section-heading">
          <div><span className="eyebrow">Доступно на Земле</span><h2>Модули в продаже</h2></div>
          <span className="shop-balance"><Coins size={16} />{state.credits} кр.</span>
        </div>
        {!externalCommands && <div className="equipment-grid">
          {visibleModules.map((module) => (
            <button
              key={module.id}
              type="button"
              className={`equipment-card ${selected?.id === module.id ? 'active' : ''} ${state.credits < module.price ? 'unaffordable' : ''}`}
              aria-pressed={selected?.id === module.id}
              aria-describedby={`equipment-${module.id}-preview`}
              onClick={() => setSelectedId(module.id)}
            >
              <EquipmentModuleCard module={module} idPrefix={`equipment-${module.id}`} credits={state.credits} />
            </button>
          ))}
        </div>}
      </section>

      <aside className="equipment-inspector" aria-label="Сравнение модуля">
        {selected ? (
          <>
            <div className="equipment-section-heading">
              <div><span className="eyebrow">Инспектор</span><h2>{selected.name}</h2></div>
              <ArrowRightLeft size={20} />
            </div>
            <p className="equipment-installed">Сейчас: <strong>{installed?.name ?? 'Пустой слот'}</strong></p>
            <table className="module-comparison">
              <thead><tr><th>Параметр</th><th>Новый</th><th>Текущий</th><th>Δ</th></tr></thead>
              <tbody>
                {statLabels.map((label) => {
                  const nextValue = selected.stats[label]
                  const currentValue = installed?.stats[label]
                  const delta = nextValue !== undefined && currentValue !== undefined ? nextValue - currentValue : null
                  return (
                    <tr key={label}>
                      <th scope="row">{label}</th>
                      <td>{nextValue ?? '—'}</td>
                      <td>{currentValue ?? '—'}</td>
                      <td className={delta !== null && delta < 0 ? 'delta-negative' : 'delta-positive'}>{delta === null ? '—' : signedDelta(delta)}</td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
            <dl className="equipment-facts">
              <div><dt>Слот</dt><dd>{slotLabels[selected.slot]}</dd></div>
              <div><dt>Состояние</dt><dd>{selected.condition}%</dd></div>
              <div><dt>На складе</dt><dd>{selected.stock}</dd></div>
            </dl>
            <button
              type="button"
              className="primary-button equipment-buy"
              hidden={externalCommands}
              disabled={Boolean(unavailableReason)}
              onClick={() => setPurchasePending(true)}
            >
              <PackageOpen size={17} />Купить в трюм
            </button>
            {!externalCommands && <p className="equipment-price">Стоимость: <strong>{selected.price} кр.</strong></p>}
            {unavailableReason && <p className="command-reason" role="alert">{unavailableReason}</p>}
            {!externalCommands && !unavailableReason && <p className="command-hint">После покупки выберите «Корабль / трюм», чтобы установить модуль вручную.</p>}
          </>
        ) : (
          <p className="command-reason" role="alert">{unavailableReason}</p>
        )}
      </aside>
      {purchasePending && selected && (
        <div className="purchase-confirmation-backdrop">
          <section className="purchase-confirmation" role="dialog" aria-modal="true" aria-label="Покупка модуля">
            <span className="eyebrow">Подтверждение сделки</span>
            <h2>Вы хотите купить?</h2>
            <p><strong>{selected.name}</strong><span>{selected.price.toLocaleString('ru-RU')} кр. · в трюм</span></p>
            <div className="purchase-confirmation-actions">
              <button type="button" className="action-button" autoFocus onClick={() => setPurchasePending(false)}>Нет</button>
              <button type="button" className="primary-button" onClick={() => {
                dispatch({ type: 'module/buy', moduleId: selected.id })
                setPurchasePending(false)
              }}>Да</button>
            </div>
          </section>
        </div>
      )}
    </div>
  )
}
