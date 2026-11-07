import { useMemo, useState } from 'react'
import { ChevronLeft, ChevronRight, PackageOpen, Ship } from 'lucide-react'
import type { Dispatch, GameState } from '../../types'

const PAGE_SIZE = 8

interface CargoItem {
  id: string
  name: string
  quantity: number
  description: string
}

function cargoItems(state: GameState): CargoItem[] {
  const commodities = state.commodities.filter(({ owned }) => owned > 0).map((commodity) => ({
    id: `commodity-${commodity.id}`,
    name: commodity.name,
    quantity: commodity.owned,
    description: commodity.legal ? 'Товар в трюме корабля' : 'Ограниченный товар в трюме корабля',
  }))
  const moduleCounts = state.cargoModules.reduce<Record<string, number>>((counts, id) => ({ ...counts, [id]: (counts[id] ?? 0) + 1 }), {})
  const modules = Object.entries(moduleCounts).map(([id, quantity]) => {
    const module = state.modules.find((candidate) => candidate.id === id)
    return {
      id: `module-${id}`,
      name: module?.name ?? id,
      quantity,
      description: module ? `Модуль · состояние ${module.condition}%` : 'Модуль в трюме корабля',
    }
  })
  return [...modules, ...commodities]
}

export function CargoInventory({ state, compact = false }: { state: GameState; compact?: boolean }) {
  const [page, setPage] = useState(0)
  const items = useMemo(() => cargoItems(state), [state])
  const pages = Math.max(1, Math.ceil(items.length / PAGE_SIZE))
  const currentPage = Math.min(page, pages - 1)
  const visible = items.slice(currentPage * PAGE_SIZE, currentPage * PAGE_SIZE + PAGE_SIZE)
  const occupied = items.reduce((sum, item) => sum + item.quantity, 0)

  return (
    <section className={`cargo-inventory ${compact ? 'compact' : ''}`} aria-label="Трюм корабля">
      <header className="inventory-title">
        <span><PackageOpen size={15} />Трюм · <b>{occupied} / {state.cargoCapacity}</b></span>
        <span className="inventory-pager">
          <button type="button" aria-label="Предыдущая страница" disabled={currentPage === 0} onClick={() => setPage(Math.max(0, currentPage - 1))}><ChevronLeft size={15} /></button>
          <span>{currentPage + 1} / {pages}</span>
          <button type="button" aria-label="Следующая страница" disabled={currentPage >= pages - 1} onClick={() => setPage(Math.min(pages - 1, currentPage + 1))}><ChevronRight size={15} /></button>
        </span>
      </header>
      <div className="inventory-slots">
        {visible.map((item) => compact ? (
          <span className="inventory-slot" key={item.id} title={item.description}>
            <PackageOpen size={22} strokeWidth={1.3} />
            <b>{item.quantity}</b>
            <small>{item.name}</small>
          </span>
        ) : (
          <button type="button" className="inventory-slot" key={item.id} title={item.description}>
            <PackageOpen size={22} strokeWidth={1.3} />
            <b>{item.quantity}</b>
            <small>{item.name}</small>
          </button>
        ))}
        {!items.length && <p className="command-hint">Трюм пуст. Купленные товары и снятые модули появятся здесь.</p>}
        {Array.from({ length: Math.max(0, PAGE_SIZE - visible.length) }, (_, index) => (
          <span className="inventory-slot empty" key={`empty-${index}`} title="Свободная ячейка трюма"><span>·</span><small>Свободно</small></span>
        ))}
      </div>
    </section>
  )
}

export function InventoryPanel({ state, dispatch }: { state: GameState; dispatch: Dispatch }) {
  return (
    <div className="inventory-layout" data-testid="inventory-panel">
      <div>
        <CargoInventory state={state} />
        <button type="button" className="text-button inventory-ship-link" onClick={() => dispatch({ type: 'overlay/open', overlay: 'ship' })}>
          <Ship size={15} />В корабль<ChevronRight size={15} />
        </button>
      </div>
      <section className="personal-inventory" aria-label="Личный инвентарь">
        <span className="eyebrow">Снаряжение пилота</span>
        <h3>Личный инвентарь</h3>
        <p>Личный инвентарь пока не передан игровым миром.</p>
        <small>Предметы, вес и перемещение между инвентарями появятся после расширения игрового контракта. Макетные предметы не используются.</small>
      </section>
    </div>
  )
}
