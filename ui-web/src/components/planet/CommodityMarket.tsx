import { useCallback, useEffect, useId, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { ArrowDownRight, ArrowUpRight, Coins, PackageOpen } from 'lucide-react'
import { cargoUsed, tradeError } from '../../state/trade'
import type { TradeSide } from '../../state/trade'
import type { Commodity, Dispatch, GameState } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'

type CategoryFilter = 'all' | Commodity['category']

const categories: { id: CategoryFilter; label: string }[] = [
  { id: 'all', label: 'Все товары' },
  { id: 'food', label: 'Продовольствие' },
  { id: 'industrial', label: 'Промышленность' },
  { id: 'luxury', label: 'Предметы роскоши' },
  { id: 'restricted', label: 'Ограниченные' },
]

interface CommodityMarketProps {
  state: GameState
  dispatch: Dispatch
  compact?: boolean
  title?: string
  counterparty?: string
  registerLocal?: (handlers: CommandLocalHandlers) => void
  externalCommands?: boolean
}

export function CommodityMarket({ state, dispatch, compact = false, title = 'Товарный рынок', counterparty, registerLocal, externalCommands = false }: CommodityMarketProps) {
  const baseId = useId()
  const [category, setCategory] = useState<CategoryFilter>('all')
  const [ticket, setTicket] = useState<{ id: string; side: TradeSide; quantity: number } | null>(null)
  const visibleCommodities = state.commodities.filter((item) => category === 'all' || item.category === category)
  const selected = ticket ? state.commodities.find((item) => item.id === ticket.id) ?? null : null
  const side = ticket?.side ?? 'buy'
  const currentCargo = cargoUsed(state)
  const maximumFor = useCallback((item: Commodity, tradeSide: TradeSide) => tradeSide === 'buy'
    ? Math.max(0, Math.min(item.stock, Math.floor(state.credits / item.price), state.cargoCapacity - currentCargo))
    : item.owned, [currentCargo, state.cargoCapacity, state.credits])
  const maxQuantity = selected ? maximumFor(selected, side) : 0
  const quantity = ticket ? (maxQuantity === 0 ? 0 : ticket.quantity) : 1
  const error = selected ? tradeError(state, side, selected.id, quantity) : null
  const total = selected ? (side === 'buy' ? selected.price : selected.sellPrice) * quantity : 0
  const cargoAfter = currentCargo + (side === 'buy' ? quantity : -quantity)
  const panelId = `${baseId}-commodity-panel`

  const setQuantity = useCallback((nextQuantity: number) => {
    setTicket((current) => current ? { ...current, quantity: nextQuantity } : current)
  }, [])

  const selectCommodity = useCallback((id: string, nextSide: TradeSide) => {
    const item = state.commodities.find((candidate) => candidate.id === id)
    setTicket({ id, side: nextSide, quantity: item && maximumFor(item, nextSide) > 0 ? 1 : 0 })
  }, [maximumFor, state.commodities])

  const completeTrade = useCallback(() => {
    if (!selected || error) return
    dispatch({ type: side === 'buy' ? 'trade/buy' : 'trade/sell', commodityId: selected.id, quantity })
    setQuantity(1)
  }, [dispatch, error, quantity, selected, setQuantity, side])

  useEffect(() => {
    registerLocal?.({
      selectCommodity,
      selectCategory: (nextCategory) => {
        if (categories.some(({ id }) => id === nextCategory)) setCategory(nextCategory as CategoryFilter)
      },
      selectSide: (nextSide) => {
        if (selected) selectCommodity(selected.id, nextSide)
      },
      setQuantity,
      confirm: completeTrade,
      getMarketCategory: () => category,
      getMarketSelection: () => ({
        commodityId: selected?.id ?? null,
        side,
        quantity,
        maxQuantity,
        unavailableReason: selected ? error : 'Выберите товар и сторону сделки, чтобы рассчитать ордер.',
        category,
      }),
    })
  }, [category, completeTrade, error, maxQuantity, quantity, registerLocal, selectCommodity, selected, setQuantity, side])

  const navigateCategory = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    let nextIndex: number | null = null
    if (event.key === 'ArrowRight') nextIndex = (index + 1) % categories.length
    if (event.key === 'ArrowLeft') nextIndex = (index - 1 + categories.length) % categories.length
    if (event.key === 'Home') nextIndex = 0
    if (event.key === 'End') nextIndex = categories.length - 1
    if (nextIndex === null) return
    event.preventDefault()
    const next = categories[nextIndex]
    setCategory(next.id)
    document.getElementById(`${baseId}-tab-${next.id}`)?.focus()
  }

  const quoteList = (quoteSide: TradeSide) => externalCommands ? <div className="commodity-quote-list" /> : (
    <div className="commodity-quote-list">
      {visibleCommodities.map((item) => {
        const price = quoteSide === 'buy' ? item.price : item.sellPrice
        const action = quoteSide === 'buy' ? 'покупка' : 'продажа'
        return (
          <button
            key={item.id}
            type="button"
            className={`commodity-quote ${ticket?.id === item.id && side === quoteSide ? 'active' : ''}`}
            aria-label={`${item.name} · ${action} за ${price} кр.`}
            aria-pressed={ticket?.id === item.id && side === quoteSide}
            onClick={() => selectCommodity(item.id, quoteSide)}
          >
            <span className="commodity-quote-name">
              <strong>{item.name}</strong>
              <span className="commodity-quote-indicators">
                <small className={item.trend >= 0 ? 'price-up' : 'price-down'}>Тренд: {item.trend > 0 ? '+' : ''}{item.trend}%</small>
                <small className={item.legal ? 'legal-label' : 'restricted-label'}>{item.legal ? 'Легальный товар' : 'Запрещённый товар'}</small>
              </span>
            </span>
            <span className="commodity-quote-meta">{quoteSide === 'buy' ? `Склад ${item.stock}` : `В трюме ${item.owned}`}</span>
            <b>{price} кр.</b>
          </button>
        )
      })}
      {!visibleCommodities.length && <p className="command-hint">В этой категории нет товаров</p>}
    </div>
  )

  return (
    <section className={`planet-market commodity-market ${compact ? 'compact' : ''}`} aria-label={title}>
      <div className="market-heading">
        <span className="eyebrow">{counterparty ? 'Прямой канал · торговля в космосе' : 'Земля · торговый ряд'}</span>
        <h1>{title}</h1>
        {counterparty && <p className="pilot-counterparty">{counterparty}</p>}
        <p>{counterparty ? 'Обмен выполняется напрямую с пилотом по видимым котировкам.' : 'Покупка слева, продажа справа. Количество и итог видны до подтверждения.'}</p>
      </div>

      <div className="commodity-market-summary">
        <span><Coins size={16} />Баланс <b>{state.credits.toLocaleString('ru-RU')} кр.</b></span>
        <span><PackageOpen size={16} />Трюм <b>{currentCargo} / {state.cargoCapacity}</b></span>
      </div>

      {!externalCommands && <div className="commodity-category-tabs" role="tablist" aria-label="Категории товаров">
        {categories.map((item, index) => (
          <button
            key={item.id}
            id={`${baseId}-tab-${item.id}`}
            type="button"
            role="tab"
            aria-selected={category === item.id}
            aria-controls={panelId}
            tabIndex={category === item.id ? 0 : -1}
            className={category === item.id ? 'active' : ''}
            onClick={() => setCategory(item.id)}
            onKeyDown={(event) => navigateCategory(event, index)}
          >
            {item.label}
          </button>
        ))}
      </div>}

      <div
        id={panelId}
        className="commodity-market-columns"
        role="tabpanel"
        aria-label={externalCommands ? categories.find((item) => item.id === category)?.label : undefined}
        aria-labelledby={externalCommands ? undefined : `${baseId}-tab-${category}`}
      >
        <section className="commodity-column buy" aria-label="Покупка товаров">
          <h2>Покупка</h2>
          {quoteList('buy')}
        </section>
        <section className="commodity-column sell" aria-label="Продажа товаров">
          <h2>Продажа</h2>
          {quoteList('sell')}
        </section>
      </div>

      <section className="trade-ticket" aria-label="Ордер на сделку">
        {selected && ticket ? (
          <>
            <div className="trade-ticket-heading">
              <div><span className="eyebrow">Ордер на сделку</span><h2>{side === 'buy' ? 'Покупка' : 'Продажа'}: {selected.name}</h2></div>
              <span className={selected.trend >= 0 ? 'price-up' : 'price-down'}>
                {selected.trend >= 0 ? <ArrowUpRight size={16} /> : <ArrowDownRight size={16} />}
                Тренд: {selected.trend > 0 ? '+' : ''}{selected.trend}%
              </span>
            </div>
            <div className="trade-ticket-facts">
              <span>Итого: {total} кр.</span>
              <span>Трюм после сделки: {cargoAfter} / {state.cargoCapacity}</span>
              <span>Склад: {selected.stock} · в трюме: {selected.owned}</span>
              <span>{selected.legal ? 'Легальный товар' : 'Запрещённый товар'}</span>
            </div>
            {!selected.legal && (
              <div className="restricted-risk">
                <span>Риск: конфискация при проверке</span>
                <small>Сделка не конфискует товар автоматически</small>
              </div>
            )}
            <div className="trade-ticket-controls">
              {!externalCommands && <input aria-label="Количество" type="number" min={maxQuantity === 0 ? 0 : 1} max={maxQuantity} value={quantity} disabled={maxQuantity === 0} onChange={(event) => setQuantity(Number(event.target.value))} />}
              {!externalCommands && <input aria-label="Количество ползунком" type="range" min={maxQuantity === 0 ? 0 : 1} max={maxQuantity} value={quantity} disabled={maxQuantity === 0} onChange={(event) => setQuantity(Number(event.target.value))} />}
              {!externalCommands && (
                <>
                  <button type="button" className="action-button" disabled={maxQuantity === 0} onClick={() => setQuantity(maxQuantity)}>Max</button>
                  <button type="button" className="primary-button" disabled={Boolean(error)} onClick={completeTrade}>{side === 'buy' ? 'Подтвердить покупку' : 'Подтвердить продажу'}</button>
                </>
              )}
            </div>
            {error && <p className="command-reason" role="alert">{error}</p>}
          </>
        ) : (
          <p className="command-hint">Выберите товар и сторону сделки, чтобы рассчитать ордер.</p>
        )}
      </section>
    </section>
  )
}
