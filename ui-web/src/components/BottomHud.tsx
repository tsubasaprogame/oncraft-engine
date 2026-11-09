import { Gauge, Map, MessageCircle, Navigation, Rocket, ScanLine, Crosshair } from 'lucide-react'
import { targetInSystem } from '../data/demo'
import type { Dispatch, GameState } from '../types'

interface BottomHudProps {
  state: GameState
  dispatch: Dispatch
  weaponsOpen?: boolean
  onWeaponsOpenChange?: (open: boolean) => void
  externalCommands?: boolean
}

export function BottomHud({ state, dispatch, weaponsOpen = false, onWeaponsOpenChange, externalCommands = false }: BottomHudProps) {
  const routeTarget = targetInSystem(state.systemId, state.route?.targetId ?? null, state.targets)
  const selected = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
  const pilotSelected = selected?.targetType === 'ship'
    && (state.targetHull[selected.id] ?? selected.maxHull) > 0

  return (
    <footer className="bottom-hud">
      <div className="ship-vitals">
        <span className="ship-avatar"><img src="./assets/player.png" alt="" /></span>
        <span className="vitals-copy">
          <span className="vitals-title"><strong>{state.shipName ?? '«Заводной»'}</strong><small>{state.runtime === 'live' ? 'LIVE · игровой мир' : 'MK II · рейнджер'}</small></span>
          <span className="meter-row">
            <span className="hull-icon" aria-hidden="true">H</span>
            <span className="meter" role="meter" aria-label="Корпус" aria-valuemin={0} aria-valuemax={100} aria-valuenow={state.hull}>
              <i style={{ width: `${state.hull}%` }} />
            </span>
            <b>{state.hull}</b>
          </span>
        </span>
      </div>

      <div className="hud-center">
        <div className="hud-route-status" aria-live="polite">
          {state.screen === 'planet' ? (
            <><strong>Корабль пришвартован</strong><small>{state.locationName ?? 'Земля · космопорт «Восток»'}</small></>
          ) : state.route ? (
            <><strong>Маршрут: {routeTarget?.name ?? state.route.targetId}</strong><small>{state.route.external ? 'Автопилот активен · координаты переданы игре' : `Осталось: ${state.route.daysRemaining} ход.`}</small></>
          ) : (
            <><strong>Свободный полёт</strong><small>Выберите цель и постройте маршрут</small></>
          )}
        </div>
        {state.screen === 'space' && (
          <div className="hud-command-bar" role="group" aria-label="Команды корабля">
            <button type="button" onClick={() => dispatch({ type: 'overlay/open', overlay: 'map' })} aria-pressed={state.overlay === 'map'}><Map size={14} />Карта M</button>
            <button type="button" disabled={!selected} aria-describedby="autopilot-reason" onClick={() => selected && dispatch({ type: 'route/set', targetId: selected.id })}><Navigation size={14} />Автопилот</button>
            <span id="autopilot-reason" className="sr-only">Выберите объект текущей системы для автопилота</span>
            <button type="button" aria-pressed={weaponsOpen} aria-controls="weapon-rail" onClick={() => onWeaponsOpenChange?.(!weaponsOpen)}><Crosshair size={14} />Оружие W</button>
            <button type="button" disabled={!pilotSelected} aria-describedby="communication-reason" onClick={() => dispatch({ type: 'overlay/open', overlay: 'communication' })}><MessageCircle size={14} />Связь T</button>
            <span id="communication-reason" className="sr-only">Выберите корабль для связи</span>
            <button type="button" disabled={!selected} aria-describedby="scanner-reason" onClick={() => dispatch({ type: 'overlay/open', overlay: 'scan' })}><ScanLine size={14} />Сканер I</button>
            <span id="scanner-reason" className="sr-only">Выберите объект для сканирования</span>
          </div>
        )}
      </div>

      <div className="hud-flight-actions">
        {state.screen === 'space' ? (
          <>
            <div className="speed-readout"><Gauge size={16} /><span><small>Скорость</small><b>{state.route ? state.shipSpeed : 0} км/с</b></span></div>
            <button type="button" className="action-button end-turn-button" onClick={() => dispatch({ type: 'turn/end' })}>
              <Navigation size={17} /><span>Завершить ход Space</span>
            </button>
          </>
        ) : !externalCommands ? (
          <button type="button" className="primary-button takeoff-button" onClick={() => dispatch({ type: 'screen/takeoff' })}>
            <Rocket size={17} /><span>Вылет</span>
          </button>
        ) : null}
      </div>
    </footer>
  )
}
