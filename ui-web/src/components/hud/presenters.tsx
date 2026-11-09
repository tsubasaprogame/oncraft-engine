import type { ReactNode } from 'react'
import { Gauge } from 'lucide-react'
import { targetInSystem } from '../../data/demo'
import type { Dispatch, GameState } from '../../types'

/**
 * Единственный источник разметки нижнего HUD.
 *
 * ## Зачем отдельный модуль
 *
 * Раньше один и тот же `<footer className="bottom-hud">` жил в двух местах:
 * `BottomHud.tsx` (город) и ветка `variant === 'hud'` в `SpaceScreen.tsx`
 * (космос). Копии разошлись: в космической версии не было командной строки,
 * в городской не было «Завершить ход». Любая правка делалась дважды и
 * неизбежно забывалась в одном месте.
 *
 * Теперь разметка одна, а различие «город/космос» — это набор слотов
 * `Body` и `Footer` в композиции `BottomHud`.
 *
 * ## Правило
 *
 * Только вид. Никаких решений «можно/нельзя» здесь не принимается —
 * доступность приходит из состояния, а причины отказов берутся из движка,
 * когда шлюз `render-api` начнёт их отдавать.
 */

/** Частицы, из которых собирается любой вариант нижнего HUD. */
export function ShipVitals({ state, detail }: { state: GameState; detail: ReactNode }) {
  return (
    <div className="ship-vitals">
      <span className="ship-avatar"><img src="./assets/player.png" alt="" /></span>
      <span className="vitals-copy">
        <span className="vitals-title">
          <strong>{state.shipName ?? '«Заводной»'}</strong>
          <small>{detail}</small>
        </span>
        <span className="meter-row">
          <span className="hull-icon" aria-hidden="true">H</span>
          <span
            className="meter"
            role="meter"
            aria-label="Корпус"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={state.hull}
          >
            <i style={{ width: `${state.hull}%` }} />
          </span>
          <b>{state.hull}</b>
        </span>
      </span>
    </div>
  )
}

/** Текстовая строка статуса по центру: где корабль и что он делает. */
export function RouteStatus({
  dockedLabel,
  dockedDetail,
  route,
  freeLabel,
  freeDetail,
}: {
  dockedLabel: string
  dockedDetail: string
  route: { name: string | null; targetId: string; external: boolean; daysRemaining: number } | null
  freeLabel: string
  freeDetail: string
}) {
  return (
    <div className="hud-route-status" aria-live="polite">
      {dockedLabel ? (
        <><strong>{dockedLabel}</strong><small>{dockedDetail}</small></>
      ) : route ? (
        <><strong>Маршрут: {route.name ?? route.targetId}</strong><small>{route.external ? 'Автопилот активен · координаты переданы игре' : `Осталось: ${route.daysRemaining} ход.`}</small></>
      ) : (
        <><strong>{freeLabel}</strong><small>{freeDetail}</small></>
      )}
    </div>
  )
}

/** Кнопка завершения хода. */
export function EndTurnButton({ dispatch }: { dispatch: Dispatch }) {
  return (
    <button type="button" className="action-button end-turn-button" onClick={() => dispatch({ type: 'turn/end' })}>
      <Gauge size={17} /><span>Завершить ход Space</span>
    </button>
  )
}

/** Скорость корабля. */
export function SpeedReadout({ speed, active }: { speed: number; active: boolean }) {
  return (
    <div className="speed-readout">
      <Gauge size={16} />
      <span><small>Скорость</small><b>{active ? speed : 0} км/с</b></span>
    </div>
  )
}

/** Маршрут выбранной цели — общий хелпер для обоих экранов. */
export function routeView(state: GameState) {
  if (!state.route) return null
  const target = targetInSystem(state.systemId, state.route.targetId, state.targets)
  return {
    name: target?.name ?? null,
    targetId: state.route.targetId,
    external: Boolean(state.route.external),
    daysRemaining: state.route.daysRemaining,
  }
}
