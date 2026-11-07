import { useMemo, useState } from 'react'
import { Coins, PackageOpen } from 'lucide-react'
import { displayId } from '../../runtime/snapshotMapper'
import type { Dispatch, GameState, MarketOffer } from '../../types'

interface LiveMarketProps {
  state: GameState
  dispatch: Dispatch
  group?: 'goods' | 'equipment'
}

const offerGroups: Record<string, string> = { ITEM: 'Товары', MODULE: 'Модули', HULL: 'Корпуса' }

export function LiveMarket({ state, dispatch, group = 'goods' }: LiveMarketProps) {
  const offers = useMemo(() => (state.marketOffers ?? []).filter((offer) => (
    group === 'goods' ? offer.kind === 'ITEM' : offer.kind !== 'ITEM'
  )), [group, state.marketOffers])
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [side, setSide] = useState<'buy' | 'sell'>('buy')
  const [quantity, setQuantity] = useState(1)
  const selected = offers.find((offer) => offer.id === selectedId) ?? offers[0] ?? null
  const maximum = selected ? side === 'buy'
    ? Math.max(0, Math.min(selected.stock, selected.price > 0 ? Math.floor(state.credits / selected.price) : 0))
    : selected.owned : 0
  const effectiveQuantity = maximum > 0 ? Math.min(Math.max(quantity, 1), maximum) : 0
  const unavailableReason = !selected
    ? 'Рынок не передал предложения. Войдите в торговое заведение.'
    : side === 'buy' && !selected.canBuy
      ? 'Покупка этого предложения сейчас недоступна'
      : maximum < 1
        ? side === 'buy' ? 'Недостаточно кредитов или товара на складе' : 'В инвентаре нет такого предмета'
        : null

  const selectOffer = (offer: MarketOffer) => {
    setSelectedId(offer.id)
    if (!offer.canBuy && offer.owned > 0) setSide('sell')
  }
  const confirm = () => {
    if (!selected || unavailableReason) return
    dispatch({ type: side === 'buy' ? 'trade/buy' : 'trade/sell', commodityId: selected.id, quantity: effectiveQuantity })
  }

  return (
    <section className="planet-market commodity-market" aria-label={group === 'goods' ? 'Товарный рынок' : 'Оборудование'}>
      <div className="market-heading">
        <span className="eyebrow">LIVE · {state.locationName ?? 'Торговое заведение'}</span>
        <h1>{group === 'goods' ? 'Товарный рынок' : 'Оборудование и корпуса'}</h1>
        <p>Предложения, остатки и результат сделки приходят из игрового мира.</p>
      </div>
      <div className="commodity-market-summary">
        <span><Coins size={16} />Баланс <b>{state.credits.toLocaleString('ru-RU')} кр.</b></span>
        <span><PackageOpen size={16} />Предложений <b>{offers.length}</b></span>
      </div>
      <div className="commodity-market-columns">
        <section className="commodity-column buy" aria-label="Предложения рынка">
          <h2>Каталог</h2>
          <div className="commodity-quote-list">
            {offers.map((offer) => (
              <button
                key={`${offer.kind}-${offer.id}`}
                type="button"
                className={`commodity-quote ${selected?.id === offer.id ? 'active' : ''}`}
                aria-pressed={selected?.id === offer.id}
                onClick={() => selectOffer(offer)}
              >
                <span className="commodity-quote-name">
                  <strong>{displayId(offer.id)}</strong>
                  <span className="commodity-quote-indicators"><small>{offerGroups[offer.kind] ?? offer.kind}</small></span>
                </span>
                <span className="commodity-quote-meta">Склад {offer.stock === Number.MAX_SAFE_INTEGER ? '∞' : offer.stock} · у вас {offer.owned}</span>
                <b>{offer.price} / {offer.sellPrice} кр.</b>
              </button>
            ))}
          </div>
        </section>
        <section className="commodity-column sell" aria-label="Ордер на сделку">
          <h2>Ордер</h2>
          {selected ? (
            <div className="trade-ticket">
              <div className="trade-ticket-heading">
                <div><span className="eyebrow">{offerGroups[selected.kind] ?? selected.kind}</span><h2>{displayId(selected.id)}</h2></div>
              </div>
              <div className="trade-ticket-facts">
                <span>Покупка: {selected.price} кр.</span>
                <span>Продажа: {selected.sellPrice} кр.</span>
                <span>У вас: {selected.owned}</span>
              </div>
              <div className="planet-tabs" role="group" aria-label="Сторона сделки">
                <button type="button" className={side === 'buy' ? 'active' : ''} aria-pressed={side === 'buy'} onClick={() => setSide('buy')}>Покупка</button>
                <button type="button" className={side === 'sell' ? 'active' : ''} aria-pressed={side === 'sell'} onClick={() => setSide('sell')}>Продажа</button>
              </div>
              <div className="trade-ticket-controls">
                <input aria-label="Количество" type="number" min={maximum ? 1 : 0} max={maximum} value={effectiveQuantity} disabled={!maximum} onChange={(event) => setQuantity(Math.min(maximum, Math.max(0, Number(event.target.value))))} />
                <button type="button" className="action-button" disabled={!maximum} onClick={() => setQuantity(maximum)}>Max</button>
                <button type="button" className="primary-button" disabled={Boolean(unavailableReason)} onClick={confirm}>
                  {side === 'buy' ? 'Подтвердить покупку' : 'Подтвердить продажу'}
                </button>
              </div>
              {unavailableReason && <p className="command-reason" role="alert">{unavailableReason}</p>}
            </div>
          ) : <p className="command-hint">{unavailableReason}</p>}
        </section>
      </div>
    </section>
  )
}
