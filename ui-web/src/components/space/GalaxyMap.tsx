import { useState } from 'react'
import { Navigation } from 'lucide-react'
import type { Dispatch, GameState, SystemId } from '../../types'

interface GalaxyMapProps {
  state: GameState
  dispatch: Dispatch
}

function systemName(systemId: SystemId) {
  if (systemId === 'sol') return 'Сол'
  if (systemId === 'vega') return 'Вега'
  return systemId
}

export function GalaxyMap({ state, dispatch }: GalaxyMapProps) {
  const [view, setView] = useState<'2d' | '3d'>('2d')
  const jumpTarget = state.targets.find((target) => (
    target.systemId === state.systemId && target.targetType === 'jump' && target.destinationSystem
  )) ?? null
  const destinationSystem = jumpTarget?.destinationSystem ?? (state.systemId === 'sol' ? 'vega' : 'sol')
  const [selectedSystem, setSelectedSystem] = useState<SystemId>(destinationSystem)
  const originName = systemName(state.systemId)
  const destinationName = jumpTarget?.name ?? systemName(destinationSystem)
  const destinationSelected = selectedSystem === destinationSystem
  const isCurrentSystem = state.systemId === selectedSystem
  const routeTarget = destinationSelected && !isCurrentSystem ? jumpTarget : null
  const reverseRouteUnavailable = destinationSelected && !isCurrentSystem && !jumpTarget
  const awaitingJump = Boolean(routeTarget && state.route?.targetId === routeTarget.id && state.route.awaitingJump)
  const fuelCost = routeTarget?.fuelCost ?? 0
  const fuelSummary = fuelCost > 0 ? `${fuelCost} ⛽` : '⛽ —'

  const setRoute = () => {
    if (!routeTarget) return
    dispatch({ type: 'route/set', targetId: routeTarget.id })
    dispatch({ type: 'overlay/close' })
  }

  return (
    <div className="galaxy-layout">
      <div className="galaxy-map-shell">
        <div className="galaxy-map-toolbar">
          <span>Навигационная проекция</span>
          <div className="galaxy-view-switch" aria-label="Проекция карты">
            {(['2d', '3d'] as const).map((mode) => (
              <button
                key={mode}
                type="button"
                className={view === mode ? 'active' : ''}
                aria-pressed={view === mode}
                onClick={() => setView(mode)}
              >
                {mode.toUpperCase()}
              </button>
            ))}
          </div>
        </div>
        <div className="galaxy-map" data-view={view} aria-label={`Направленный маршрут ${originName} — ${destinationName}`}>
          <div className="galaxy-map-plane" data-testid="galaxy-map-plane">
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
              className={`system-node system-sol ${selectedSystem === state.systemId ? 'selected' : ''}`}
              onClick={() => setSelectedSystem(state.systemId)}
              aria-pressed={selectedSystem === state.systemId}
            >
              <span /><strong>{originName}</strong><small>Вы здесь</small>
            </button>
            <button
              type="button"
              className={`system-node system-vega ${destinationSelected ? 'selected' : ''}`}
              onClick={() => setSelectedSystem(destinationSystem)}
              aria-pressed={destinationSelected}
            >
              <span /><strong>{destinationName}</strong><small>{state.systemId === destinationSystem ? 'Вы здесь' : 'Точка перехода'}</small>
            </button>
          </div>
        </div>
      </div>

      <aside className="galaxy-details">
        <span className="eyebrow">Направленный маршрут</span>
        <h3>{destinationSelected ? destinationName : originName}</h3>
        <p>{routeTarget ? `Через точку перехода «${destinationName}»` : reverseRouteUnavailable ? 'Обратный переход не задан' : 'Текущая исходная система'}</p>
        <dl className="data-list">
          <div><dt>Стоимость прыжка</dt><dd>{routeTarget ? fuelCost > 0 ? fuelCost : '—' : 0}</dd></div>
          <div><dt>Текущее топливо</dt><dd>{state.fuel}</dd></div>
          <div><dt>Маршрут до точки перехода</dt><dd>{routeTarget ? `${routeTarget.routeDays} ход.` : '—'}</dd></div>
        </dl>

        {routeTarget && (
          <section className="galaxy-route-summary" aria-label="Сводка маршрута">
            <div className="galaxy-route-total" data-testid="galaxy-route-total">1 переход · {fuelSummary}</div>
            <div className="galaxy-route-segment" data-testid="galaxy-route-segment">
              {originName} → {destinationName} · 1 прыжок · {fuelSummary}
            </div>
          </section>
        )}

        {reverseRouteUnavailable && (
          <p className="overlay-note">{state.runtime === 'live'
            ? 'Обратный маршрут недоступен: точка перехода не найдена в текущем снимке'
            : 'Обратный маршрут к Солу недоступен в демо: задан только переход Сол → Вега'}</p>
        )}
        {jumpTarget && state.route?.targetId === jumpTarget.id && !state.route.awaitingJump && (
          <p className="overlay-note">До точки перехода: {state.route.daysRemaining} ход.</p>
        )}

        {awaitingJump && (
          <button type="button" className="primary-button full-width" onClick={() => dispatch({ type: 'jump/perform' })}>
            Прыжок
          </button>
        )}
        {routeTarget ? (
          <button type="button" className="primary-button full-width" onClick={setRoute}>
            <Navigation size={16} />Проложить к точке перехода
          </button>
        ) : (
          <button type="button" className="primary-button full-width" disabled>
            {reverseRouteUnavailable ? 'Обратный маршрут недоступен' : isCurrentSystem ? 'Текущая система' : 'Маршрут недоступен'}
          </button>
        )}
      </aside>
    </div>
  )
}
