import type { GameState } from '../../types'
import type { PanelDefinition } from '../../ui/panels'
import {
  EndTurnButton,
  ShipVitals,
  SpeedReadout,
  RouteStatus,
  routeView,
} from './presenters'

/**
 * Композиция нижнего HUD: две независимые полосы.
 *
 * - `Body` — левый блок (корпус корабля) и центр (статус маршрута + командная
 *   строка). В городе командной строки нет, в космосе есть.
 * - `Footer` — правый блок действий. В городе это единственная кнопка
 *   «Вылет», в космосе скорость и завершение хода.
 *
 * Так одно и то же место экрана описывается один раз, а вариант — это выбор
 * слотов, а не копия разметки.
 */

interface HudSlotsProps {
  state: GameState
  dispatch: Parameters<typeof EndTurnButton>[0]['dispatch']
  weaponsOpen?: boolean
  onWeaponsOpenChange?: (open: boolean) => void
  externalCommands?: boolean
}

/** Левый блок: имя корабля, режим, полоса корпуса. */
export function Body({ state }: HudSlotsProps) {
  const detail = state.screen === 'planet'
    ? `Пришвартован · ${state.locationName ?? 'космопорт'}`
    : state.runtime === 'live'
      ? 'LIVE · игровой мир'
      : 'MK II · рейнджер'
  return <ShipVitals state={state} detail={detail} />
}

/** Центр: статус плюс команды, если экран космический. */
export function Center({ state }: HudSlotsProps) {
  const route = routeView(state)
  const docked = state.screen === 'planet'
  return (
    <div className="hud-center">
      <RouteStatus
        dockedLabel={docked ? 'Корабль пришвартован' : ''}
        dockedDetail={state.locationName ?? 'Земля · космопорт «Восток»'}
        route={docked ? null : route}
        freeLabel="Свободный полёт"
        freeDetail="Выберите цель и постройте маршрут"
      />
    </div>
  )
}

/** Правый блок космоса: скорость и завершение хода. */
export function Footer({ state, dispatch }: HudSlotsProps) {
  const route = routeView(state)
  const speedActive = state.runtime === 'live' || Boolean(route)
  return (
    <div className="hud-flight-actions">
      <SpeedReadout speed={state.shipSpeed} active={speedActive} />
      <EndTurnButton dispatch={dispatch} />
    </div>
  )
}

/**
 * Нижний HUD как панель раскладки.
 *
 * `space.hud` и городская полоса ссылаются на этот компонент, поэтому
 * редактор раскладки и оба экрана показывают один и тот же вид.
 */
export const bottomHudPanel: PanelDefinition = {
  id: 'hud.bottom',
  label: 'Нижний HUD',
  description: 'Корпус корабля, статус маршрута и действия хода',
  icon: null,
  minWidth: 12,
  minHeight: 2,
  render: (context) => (
    <footer className="bottom-hud">
      <Body state={context.state} dispatch={context.dispatch} />
      <Center state={context.state} dispatch={context.dispatch} />
      <Footer state={context.state} dispatch={context.dispatch} />
    </footer>
  ),
}
