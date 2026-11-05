import { useState } from 'react'
import { Navigation } from 'lucide-react'
import { demoTargets } from '../../data/demo'
import type { Dispatch, GameState, SystemId } from '../../types'

interface GalaxyMapProps {
  state: GameState
  dispatch: Dispatch
}

const jumpTarget = demoTargets.find((target) => target.id === 'jump-vega')!

export function GalaxyMap({ state, dispatch }: GalaxyMapProps) {
  const [selectedSystem, setSelectedSystem] = useState<SystemId>('vega')
  const vegaSelected = selectedSystem === 'vega'
  const isCurrentSystem = state.systemId === selectedSystem
  const reverseRouteUnavailable = !vegaSelected && state.systemId === 'vega'
  const awaitingJump = state.route?.targetId === 'jump-vega' && state.route.awaitingJump

  const setRoute = () => {
    dispatch({ type: 'route/set', targetId: 'jump-vega' })
    dispatch({ type: 'overlay/close' })
  }

  return (
    <div className="galaxy-layout">
      <div className="galaxy-map" aria-label="Направленный маршрут Сол — Вега">
        <svg viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
          <defs>
            <marker id="galaxy-route-arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto" markerUnits="strokeWidth">
              <path d="M0 0 L8 4 L0 8 Z" />
            </marker>
          </defs>
          <path className="galaxy-route-path" d="M48 52 L22 26" markerEnd="url(#galaxy-route-arrow)" />
        </svg>
        <button
          type="button"
          className={`system-node system-sol ${selectedSystem === 'sol' ? 'selected' : ''}`}
          onClick={() => setSelectedSystem('sol')}
          aria-pressed={selectedSystem === 'sol'}
        >
          <span /><strong>Сол</strong><small>{state.systemId === 'sol' ? 'Вы здесь' : 'Исходная система'}</small>
        </button>
        <button
          type="button"
          className={`system-node system-vega ${vegaSelected ? 'selected' : ''}`}
          onClick={() => setSelectedSystem('vega')}
          aria-pressed={vegaSelected}
        >
          <span /><strong>Вега</strong><small>{state.systemId === 'vega' ? 'Вы здесь' : 'Торговый узел'}</small>
        </button>
      </div>

      <aside className="galaxy-details">
        <span className="eyebrow">Направленный маршрут</span>
        <h3>{vegaSelected ? 'Вега' : 'Сол'}</h3>
        <p>{vegaSelected ? 'Через точку перехода «Вега»' : reverseRouteUnavailable ? 'Обратный переход не задан' : 'Текущая исходная система'}</p>
        <dl className="data-list">
          <div><dt>Стоимость прыжка</dt><dd>{vegaSelected ? jumpTarget.fuelCost : 0}</dd></div>
          <div><dt>Текущее топливо</dt><dd>{state.fuel}</dd></div>
          <div><dt>Маршрут до точки перехода</dt><dd>{vegaSelected ? `${jumpTarget.routeDays} ход.` : '—'}</dd></div>
        </dl>

        {reverseRouteUnavailable && (
          <p className="overlay-note">Обратный маршрут к Солу недоступен в демо: задан только переход Сол → Вега</p>
        )}
        {state.route?.targetId === 'jump-vega' && !state.route.awaitingJump && (
          <p className="overlay-note">До точки перехода: {state.route.daysRemaining} ход.</p>
        )}

        {awaitingJump && (
          <button type="button" className="primary-button full-width" onClick={() => dispatch({ type: 'jump/perform' })}>
            Прыжок
          </button>
        )}
        {vegaSelected && !isCurrentSystem ? (
          <button type="button" className="primary-button full-width" onClick={setRoute}>
            <Navigation size={16} />Проложить к точке перехода
          </button>
        ) : (
          <button type="button" className="primary-button full-width" disabled>
            {reverseRouteUnavailable ? 'Обратный маршрут недоступен' : 'Текущая система'}
          </button>
        )}
      </aside>
    </div>
  )
}
